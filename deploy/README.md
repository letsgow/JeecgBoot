# 阿里云效流水线部署指南（后端 jar）

本文档描述如何用**阿里云效流水线**把 `jeecg-boot` 后端打成 jar 并部署到 ECS。
前端 `jeecgboot-vue3` 不在流水线范围内，手动构建 + 手动发布，见第 7 节
（nginx 配置模板在 `deploy/nginx/jeecg.aefree.com.conf`）。

---

## 1. 方案概览

```
Codeup 代码库 (fm_main)
        │  push 自动触发
        ▼
┌────────────────────────────────────────────────────────────┐
│ 云效流水线                                                  │
│                                                            │
│ 阶段一：构建后端                                             │
│   1. 缓存恢复   ~/.m2/repository                            │
│   2. Java 构建  JDK 17 + Maven                              │
│                 mvn -B -f jeecg-boot/pom.xml clean package   │
│                     -Pprod -Dmaven.test.skip=true           │
│   3. 构建物上传 jar + deploy/deploy.sh → package.tgz         │
│   4. 缓存保存                                               │
│                                                            │
│ 阶段二：部署到 ECS                                          │
│   1. 主机部署   → 主机组                                    │
│       下载制品到 /var/www/jeecg-boot/incoming/package.tgz     │
│       解压 → 执行制品里的 deploy/deploy.sh deploy            │
│       停旧进程 → 备份旧 jar → 换新 jar → 启动 → 健康检查       │
│       健康检查失败自动回滚到上一个版本                        │
└────────────────────────────────────────────────────────────┘
        │
        ▼
ECS: /var/www/jeecg-boot/
     ├── incoming/package.tgz             ← 云效下载的制品
     ├── app/jeecg-system-start.jar       ← 每次部署覆盖
     ├── app/jeecg-system-start.pid
     ├── app/backup/                      ← 历史版本，支持一键回滚
     ├── logs/console.log                 ← 应用控制台输出
     └── jeecgboot_web/dist/              ← 前端构建产物（手动发布，见第 7 节）

MySQL / Redis / pgvector 沿用当前已有的阿里云实例（不部署在 ECS 上）
```

核心思路：**生产配置写进代码库（`application-prod.yml` 打进 jar），部署脚本随制品一起
下发**。服务器上不维护任何配置文件，也不需要预先安装 `deploy/`；部署脚本永远和本次
jar 版本配套。

代价有两个，动手前请确认可接受：

1. 改配置（换库、改密码、改端口）必须**重新构建发版**；
2. 数据库/Redis/向量库的**真实密码会进入代码库历史和制品**，注意代码库权限和制品访问范围。

> 只有 `deploy/deploy.sh`：它自己会创建 `app/`、`app/backup/`、`logs/` 等运行目录，
> 也会在找不到外置配置时直接使用 jar 内置配置（只会打印一行 WARNING，不影响部署）。
> `deploy/ecs-init.sh` 在当前方案下**不需要执行**，保留仅为「想把脚本常驻在服务器上」
> 这种可选场景。

---

## 2. 第一步：准备 ECS

**内存要求**：本方案默认按小内存档启动（`-Xmx512m`），但 JVM 的堆外开销（metaspace、
code cache、堆外直接内存、线程栈）还有 300~400MB，所以进程 RSS 大致 **800MB~1.1GB**。
也就是说**这台 ECS 至少 2GB 内存**；1GB 的机器即使把参数调到极限，也容易在启动阶段
`OutOfMemoryError`（参数逐项说明见 4.5）。

### 2.1 装 JDK 17（运行 jar 用）

```bash
# Ubuntu / Debian
sudo apt-get update
sudo apt-get install -y openjdk-17-jre-headless

# Alibaba Cloud Linux / Anolis / CentOS
sudo yum install -y java-17-openjdk-headless
```

**这台服务器可能还有别的项目在用 Java 8：不要卸载 Java 8，也不要改系统默认 Java。**
装完核对一下：

```bash
ls -l /usr/lib/jvm/                                       # Java 17 和 Java 8 会并存
/usr/lib/jvm/java-17-openjdk-amd64/bin/java -version       # 能看到 openjdk version "17.x" 就对了
java -version                                             # 默认仍可能是 1.8.0_xxx，属于预期，不用改
sudo update-alternatives --config java                    # 只有默认被切到 17 且别的项目需要 8 时才用
```

记住 Java 17 的完整路径（本机实测是 `/usr/lib/jvm/java-17-openjdk-amd64/bin/java`；
`java-1.17.0-openjdk-amd64` 只是指向同一个目录的别名软链），阶段二的部署命令要用它填
`JAVA_BIN`。如果没有 `JAVA_BIN` 也没有 `JAVA_HOME`，`deploy.sh` 会用 `command -v java`
（也就是系统默认 Java），在默认还是 Java 8 的机器上会直接以 `JDK 17+ is required ...`
失败退出。

### 2.2 目录与权限

`deploy.sh` 会自建 `app/`、`app/backup/`、`logs/`，云效部署脚本会自建 `incoming/`，
所以这一步只是为了先把权限定好（例如以后想让非 root 用户跑应用）：

```bash
mkdir -p /var/www/jeecg-boot/incoming
```

> ⚠️ 不要把 `/var/www/jeecg-boot` 配成 nginx 可静态下载的目录，否则 jar、pid 文件、
> 日志会被公网直接访问。

### 2.3 确认端口空闲

```bash
ss -lntp 'sport = :5090'   # 无输出表示 5090 空闲
```

本方案端口是 **5090**，写在两个地方且必须一致：jar 内置的
`application-prod.yml` 的 `server.port`，和 `deploy.sh` 的 `SERVER_PORT`（用于健康检查）。

### 2.4 创建主机组

云效控制台 → *主机管理 / 主机组* → 新建主机组（例如 `jeecg-ecs`）→ 添加主机。
阿里云 ECS 可以一键接入（走云助手，不用手动输 SSH 密码）；非阿里云主机按页面提示在
主机上执行安装命令。等主机状态变成「在线」再往下走。

### 2.5 确认 ECS 能连到中间件（强烈建议先测）

当前的 `application-prod.yml` 里 MySQL 用的是**公网地址**、Redis 用的是**域名**。
如果 ECS 出不了公网、或 RDS/Redis 的白名单里没有 ECS 的出口 IP，jar 会在启动阶段
直接报连接错误（或健康检查里的 `"success":false`）。发版前先在 ECS 上测一次 TCP 连通性：

```bash
timeout 5 bash -c '</dev/tcp/39.108.227.95/3306'                      && echo "mysql tcp ok"
timeout 5 bash -c '</dev/tcp/r-wz9fmp8o3b12zb12fqpd.redis.rds.aliyuncs.com/6379' && echo "redis tcp ok"
```

有输出即为可达。不通就先去控制台把 ECS 的 (私网) IP 加进 RDS / Redis 白名单，或把配置
改成 VPC 内网地址（改完要**重新发版**，因为配置在 jar 里）。

---

## 3. 第二步：配置流水线

云效 → *流水线* → 新建流水线 → 选择 **「Java · 构建部署到主机」** 模板（或空白模板自己加
阶段）。下面按模板里出现的步骤顺序说明。

> 不同版本云效的步骤名称略有差别，认准「Java 构建 / 构建物上传 / 主机部署」这三类即可。

### 3.1 流水线源

| 配置项 | 值 |
| --- | --- |
| 代码源 | 你的 Codeup 代码库 |
| 默认分支 | `fm_main` |
| 触发方式 | 代码提交自动触发（也可以只保留手动触发，先手动跑通） |
| 触发分支/路径 | 分支 `fm_main`；如果不想每次改文档都发版，可加路径过滤 `jeecg-boot/**`、`deploy/**` |

### 3.2 阶段一：构建后端

**步骤 1：缓存（恢复）**

| 配置项 | 值 |
| --- | --- |
| 缓存路径 | `/root/.m2/repository` |
| 缓存 key | `maven-${pom.xml 的 hash}` 或自定义固定 key（例如 `jeecg-m2`） |

**步骤 2：Java 构建**

| 配置项 | 值 |
| --- | --- |
| 任务类型 | Java 构建 |
| JDK 版本 | 17（下拉里没有 17 就选「其他构建环境 / 自定义镜像」） |
| Maven 版本 | 3.9.x 以上任意版本 |
| Maven settings.xml | **留空**（见下方说明） |
| 构建命令 | 见下方 |
| 构建路径 | 留空（命令里用 `-f` 指定 POM） |

```bash
set -e

java -version
mvn -version

mvn -B -f jeecg-boot/pom.xml clean package -Pprod -Dmaven.test.skip=true
```

- `-f jeecg-boot/pom.xml`：后端在 `jeecg-boot/` 子目录里，不用 `cd` 也能指定父 POM。
- `-Pprod` 激活 Maven 的 `prod` profile，把 `application.yml` 里的
  `spring.profiles.active: '@profile.name@'` 替换成 `prod`。
- `-Dmaven.test.skip=true` 是**跳过测试代码的编译**。不能用 `-DskipTests`：它仍然编译
  `src/test/java`，而仓库里 `jeecg-system-start` 的两个测试类
  （`MockControllerTest`、`SampleTest`）引用了**已经不存在**的 `org.jeecg.modules.demo.*`
  类，会导致 `maven-compiler-plugin:testCompile` 报 `程序包 org.jeecg.modules.demo.mock 不存在`。
  这是发布打包的临时绕过，没有删测试也没有改 POM。
- **不要用 `deploy/maven-settings.xml` 做 `-s`**：它的 `mirrorOf` 是 `*`，会把 `jeecg`
  私库（`https://maven.jeecg.com/...`）的请求也镜像到阿里云公共库，导致专用依赖下载失败。
  父 POM 已经声明了 aliyun + jeecg 两个仓库，用默认 settings 即可。
- 首次构建要拉全量依赖，10~20 分钟很正常，之后有缓存会快很多。

**步骤 3：构建物上传**

| 配置项 | 值 |
| --- | --- |
| 制品来源 | 本阶段构建产物（「云效公共存储空间」或「Packages 制品仓库」） |
| 构建物路径 | 两行，见下方 |
| 制品名 | `package.tgz` |
| 制品中包含打包路径的目录 | **必须勾选** |

构建物路径（相对仓库根目录，一行一个）：

```
jeecg-boot/jeecg-module-system/jeecg-system-start/target/jeecg-system-start-3.9.5.jar
deploy/deploy.sh
```

⚠️ **必须两行都填**。只填 jar 那一行的话，制品里就只有 `jeecg-boot/...`，阶段二会报
`ERROR: deploy/deploy.sh is missing from the artifact`。（也可以用 `deploy` 整个目录，
解压后同样是 `<解压目录>/deploy/deploy.sh`。）

- 勾选「制品中包含打包路径的目录」后，解压出来的目录结构是
  `<解压目录>/jeecg-boot/.../target/jeecg-system-start-3.9.5.jar` 和
  `<解压目录>/deploy/deploy.sh`，与阶段二脚本里写死的路径一一对应。
- 制品名必须是 `package.tgz`，阶段二的 `PACKAGE` 变量依赖它。
- ⚠️ 路径里的 `3.9.5` 是硬编码版本号，升级版本后这里要同步改（如果输入框支持通配符
  也可以写 `.../target/jeecg-system-start-*.jar`，但阶段二的 `JAR` 变量同样要改）。
- ⚠️ 这个 fat jar 体积几百 MB。免费存储空间/流量不够时可以把制品放 OSS，部署时再从
  OSS 拉取。

**步骤 4：缓存（保存）**：同一路径 `/root/.m2/repository`，放在构建之后。

### 3.3 阶段二：部署到 ECS

**步骤 1：主机部署**

| 配置项 | 值 |
| --- | --- |
| 主机组 | `jeecg-ecs`（2.4 里创建的那个） |
| 下载制品 | 阶段一上传的 `package.tgz` |
| 下载路径 | `/var/www/jeecg-boot/incoming/package.tgz` |
| 执行用户 | `root`（监听 5090 不需要 root，但脚本要写 `/var/www/jeecg-boot`） |
| 部署策略 | 单台直接部署，或分批发布 |
| 执行命令 | 见下方整段脚本 |

> ⚠️ **下载路径必须和脚本里的 `PACKAGE` 逐字一致**。历史上部署「静默失败、没有任何
> 日志」就是因为这两处不一致：路径错了 `test -f` 返回非 0，在 `set -e` 下脚本直接退出，
> 不打印任何信息，也根本走不到启动 Java 那一步。

执行命令（整段粘贴，**注意不要用行尾 `\` 续行**）：

```bash
set -eu

# 必须与云效「主机部署 → 下载路径」逐字一致
PACKAGE="/var/www/jeecg-boot/incoming/package.tgz"
WORK_ROOT="/var/www/jeecg-boot/incoming"

if [ ! -f "$PACKAGE" ]; then
  echo "ERROR: artifact not found at ${PACKAGE}, check the Yunxiao download path"
  exit 1
fi

# 每次解压到独立临时目录，避免混入上次的脚本或 jar
mkdir -p "$WORK_ROOT"
WORK_DIR="$(mktemp -d "${WORK_ROOT}/release.XXXXXX")"

# 仅清理本次临时解压目录，不清理应用、日志和备份
trap 'rm -rf -- "$WORK_DIR"' EXIT

tar -xzf "$PACKAGE" -C "$WORK_DIR"

JAR="$WORK_DIR/jeecg-boot/jeecg-module-system/jeecg-system-start/target/jeecg-system-start-3.9.5.jar"

# 文件不齐就直接失败，不碰正在运行的应用。两种缺失分开报，省得靠 ls 猜
if [ ! -f "$JAR" ]; then
  echo "ERROR: jar is missing from the artifact, expected: ${JAR}"
  echo "       检查「构建物上传 → 构建物路径」里 jar 那一行（版本号 3.9.5 变了就要同步改）"
  ls -R "$WORK_DIR" | head -n 40
  exit 1
fi

if [ ! -f "$WORK_DIR/deploy/deploy.sh" ]; then
  echo "ERROR: deploy/deploy.sh is missing from the artifact"
  echo "       在「构建物上传 → 构建物路径」里补一行 deploy/deploy.sh，然后重新运行流水线"
  ls -R "$WORK_DIR" | head -n 40
  exit 1
fi

# 必须 export：没有 export 的 shell 变量不会传给子进程 bash
export APP_HOME="/var/www/jeecg-boot"
export SPRING_PROFILE="prod"
export SERVER_PORT="5090"
export JAR_PATH="$JAR"
# 服务器默认 java 可能是 1.8，这里显式指向 Java 17（路径以 ls -l /usr/lib/jvm/ 为准）
export JAVA_BIN="/usr/lib/jvm/java-17-openjdk-amd64/bin/java"

bash "$WORK_DIR/deploy/deploy.sh" deploy
```

三个容易踩的坑：

1. **别用行尾 `\` 续行赋多个变量。** `A="x"\` + 换行 + `B="y" \` 的反斜杠续行是「删除
   反斜杠和换行后直接拼接、不补空格」，结果 `APP_HOME` 会变成
   `/var/www/jeecg-bootSPRING_PROFILE=prod`，应用被装到怪目录里，而你按
   `/var/www/jeecg-boot` 查日志会什么都找不到。用逐行 `export` 最稳。
2. **必须 `export`。** 单独一行的 `APP_HOME=/var/www/jeecg-boot` 只是当前 shell 的局部
   变量，子进程 `bash deploy.sh` 读不到。
3. **`JAVA_BIN` 必须指向 Java 17。** 否则会在 java 版本检查阶段失败退出。

设了 `set -e` 的部署脚本任务，`deploy.sh` 返回非 0 时流水线会标红，健康检查失败会自动
回滚，所以不需要再写额外的回滚步骤。

**步骤 2（可选）：人工卡点 / 通知**

生产环境建议在部署前加人工确认；部署后接钉钉/企业微信通知。

### 3.4 关于流水线 YAML

云效支持「YAML 模式」把流水线定义存进代码库。如果你们要这么做，建议：

1. 先用界面把流水线配通、跑成功；
2. 在流水线设置里切到 YAML 模式，让控制台生成一份等价的 YAML 骨架；
3. 再按需手工调整。

不要照着网上的示例手写 YAML（各版本字段名不完全一致），以控制台生成的为准。

---

## 4. deploy.sh 行为说明

### 4.1 命令

| 命令 | 作用 |
| --- | --- |
| `deploy.sh` / `deploy.sh deploy` | 流水线调用：找制品 → 备份 → 停 → 换 → 启 → 健康检查 → 失败自动回滚 |
| `deploy.sh status` | 看进程、健康检查状态、可回滚到的版本 |
| `deploy.sh stop` / `start` / `restart` | 手动启停 |
| `deploy.sh rollback` | 与上一个版本互换（再执行一次就换回来） |
| `deploy.sh logs` | 跟踪控制台日志 |

在服务器上手动排障时记得带上 `APP_HOME`，否则会去看默认目录之外的旧路径：

```bash
APP_HOME=/var/www/jeecg-boot bash /var/www/jeecg-boot/deploy/deploy.sh status
```

### 4.2 可覆盖的环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `APP_HOME` | `/var/www/jeecg-boot` | 应用根目录（`app/`、`logs/`、`incoming/` 都在它下面） |
| `JAVA_BIN` | 空 | Java 17 可执行文件的绝对路径，优先级最高；服务器默认 java 是 1.8 时必须设 |
| `JAVA_HOME` | 空 | 没设 `JAVA_BIN` 时会用 `${JAVA_HOME}/bin/java` |
| `SPRING_PROFILE` | `prod` | 启动 profile，作为命令行参数传入（优先级最高） |
| `SERVER_PORT` | `5090` | **只用于健康检查**，不会改应用监听端口；须与 `application-prod.yml` 的 `server.port` 一致 |
| `JAR_PATH` | 空 | 显式指定本次制品路径，优先级高于自动查找 |
| `JVM_OPTS` | `-Xms192m -Xmx512m -Xss512k ...`（小内存档，详见 4.5） | 流水线里 `export JVM_OPTS=...` 可整体覆盖，不用重新构建 |
| `HEALTH_CHECK_TIMEOUT` | `300` | 健康检查超时（秒），应用启动慢可调大 |
| `STOP_TIMEOUT` | `45` | 优雅停机等待（秒），超时后 SIGKILL |
| `KEEP_BACKUPS` | `5` | 保留多少个历史 jar |
| `MIN_JAR_SIZE_MB` | `30` | 制品小于这个体积就认为是坏包 |

`JAR_PATH` 没设时，脚本会在 `$PWD`、`$INCOMING_DIR`（`${APP_HOME}/incoming`）、
`${HOME}/yunxiao` 里找最新的 `jeecg-system-start*.jar`。流水线里已经显式传了 `JAR_PATH`，
所以不依赖这个查找逻辑。

### 4.3 配置是怎么被加载的

`deploy.sh` 启动 jar 时会把工作目录切到 `/var/www/jeecg-boot/app`，启动命令是：

```
java $JVM_OPTS -jar app/jeecg-system-start.jar --spring.profiles.active=prod
```

配置优先级从高到低：

1. 命令行参数 `--spring.profiles.active=prod`（所以 profile 不会被弄丢）；
2. `app/config/application-prod.yml`（如果存在，**本方案默认不存在**）；
3. jar 内置的 `classpath:/application-prod.yml`（**本方案实际生效的就是这一层**）。

第 2、3 层是**按 key 合并**的，不是整文件替换。所以临时排查问题（例如换 DB 地址）时，
可以在 `app/config/application-prod.yml` 里只写要覆盖的那几个 key，重启即可生效，
不用发版；排查完删掉文件再重启就回到 jar 内置配置。

日志：`logback-spring.xml` 里 `LOG_HOME` 是 `../logs`，而进程工作目录是
`app/`，所以文件日志会落在 `/var/www/jeecg-boot/logs/`。当前配置里 FILE/HTML appender
都被注释掉了，只有 STDOUT，而 `deploy.sh` 把 STDOUT 重定向到了
`/var/www/jeecg-boot/logs/console.log`。

### 4.4 健康检查接口

```
http://127.0.0.1:5090/jeecg-boot/sys/randomImage/deploy-health
```

为什么选它：`LoginController` 是 `@RequestMapping("/sys")` + `@GetMapping("/randomImage/{key}")`，
所以任意 key 都能命中（这里用 `deploy-health`）；`/sys/randomImage/**` 在 `ShiroConfig`
里是匿名接口，不需要登录；接口内部会往 Redis 写一个验证码，因此能同时反映
**应用启动成功 + Redis 可用**。

⚠️ **判定成功不只看 HTTP 200**。`deploy.sh` 要求响应体里带 `"success":true`，因为：

- Redis 连不上时，接口内部 catch 住异常并 `error500`，**HTTP 状态码仍然是 200**，只有 body 是
  `{"success":false,"code":500}`；
- 路径写错时，`JeecgBootExceptionHandler` 会把 `NoHandlerFoundException` 渲染成 HTTP 200 的
  JSON（`Result.error(404, ...)`）。

只看状态码的话，「Redis 配错」和「接口路径写错」都会被当成部署成功。所以别把
`HEALTH_CHECK_URL` 换成成功时不返回 `"success":true` 的接口（否则健康门槛会失效）。
要换成别的接口就同时改 `HEALTH_CHECK_URL`，并确认它成功时返回 `"success":true`。

Vue 前端不涉及这个接口；`SERVER_PORT` 只用于健康检查，改端口时记得和
`application-prod.yml` 的 `server.port` 保持一致。

### 4.5 JVM 内存参数（小内存机器）

`deploy.sh` 里的默认值已经是**小内存档**，适合 2C2G、或与其他项目共用一台机器的情况。
想知道"到底会占多少内存"，下面这行就是完整默认值：

```bash
export JVM_OPTS="-Xms192m -Xmx512m -Xss512k -XX:MaxMetaspaceSize=320m -XX:MaxDirectMemorySize=96m -XX:CICompilerCount=2 -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/var/www/jeecg-boot/logs -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai"
```

（脚本里的默认值就是把 `-XX:HeapDumpPath=/var/www/jeecg-boot/logs` 换成 `${LOG_DIR}`。）

| 参数 | 作用 |
| --- | --- |
| `-Xms192m` | 初始堆取小值。原来的 `-Xms1g` 会让 JVM 在启动那一刻就向系统提交 1GB 堆，是"启动内存高"的主因 |
| `-Xmx512m` | 堆上限。**这一项不是进程总内存**，见下面的说明 |
| `-Xss512k` | 线程栈由默认 1M 减半；Tomcat/Quartz/Druid 线程加起来差别可观 |
| `-XX:MaxMetaspaceSize=320m` | 给 metaspace 封顶。**不要低于 256m**：这个应用反射和动态代理多，太低会 `OutOfMemoryError: Metaspace`（直接崩，恢复不了） |
| `-XX:MaxDirectMemorySize=96m` | 不写的话默认等于 `-Xmx`，等于悄悄给堆外内存留了 512m 额度 |
| `-XX:CICompilerCount=2` | JIT 编译线程数，核多的机器默认会起 3~4 个 |
| `-XX:TieredStopAtLevel=1` | 只跑 C1，不生成 C2 优化代码，省 code cache 和编译内存；代价是吞吐略低，测试环境可接受，在意性能就删掉这一项 |
| `-XX:+UseSerialGC` | 小堆下串行 GC 自身的开销（并发线程、记忆集）比 G1 小；停顿会略长 |
| `-XX:+HeapDumpOnOutOfMemoryError` | 不占常驻内存。OOM 时在 `logs/` 留一个 `.hprof`，能直接看出是堆不够还是 metaspace 不够 |

**"堆设 512m"不等于"进程占 512m"。** `-Xmx` 只管 Java 堆，堆外还有几块固定开销：

- **metaspace 250~400MB**：这个 fat jar 约 340MB，含 JimuReport、JimuBI、langchain4j
  各厂商 SDK、Apache Tika/POI、LiteFlow/GraalJS、Kotlin 脚本引擎，类加载量很大；
- code cache 50~120MB、堆外直接内存几十 MB、线程栈若干；

所以**进程 RSS 大约 800MB ~ 1.1GB**，这台 ECS **至少 2GB 内存**。1GB 的机器把参数调到极限
也很容易在启动阶段 OOM。

调整方向：

- 启动阶段 OOM，或健康检查一直是 `HTTP 000` → `-Xmx` 加档（`768m` → `1024m`），同时把
  `-Xms` 提到 `256m`~`384m`；
- 想再省 → `-Xmx384m`，但报表导出、大 Excel/文档导入、AI 长上下文会更容易 OOM；
- 只调 `-Xmx` 不够：**堆 + metaspace + 堆外**才决定真实占用，三个要一起看。

改参数的两种方式：

1. **流水线执行命令里 `export JVM_OPTS=...`（推荐）**：脚本用的是 `${JVM_OPTS:-默认值}`，
   环境变量优先，**不用重新构建制品**，改完重跑流水线即可。
   ⚠️ `-XX:HeapDumpPath` 要写死 `/var/www/jeecg-boot/logs`；在流水线里写 `${LOG_DIR}`
   会被展开成空字符串，等于没设。
2. 改 `deploy/deploy.sh` 的默认值（要重新构建制品），适合把某一档固化成长期默认。

除 JVM 参数外，`application-prod.yml` 里也顺手把三个和内存相关的值往小收了
（改配置要**重新发版**）：`server.tomcat.threads.max: 50`、
`spring.quartz...threadPool.threadCount: 3`、
`spring.datasource.dynamic.druid` 的 `maxActive: 20` / `initial-size: 1` / `min-idle: 1`
（这三个原来是上游默认的 `5 / 5 / 1000`）。

确认效果（启动 10 分钟后再看，启动瞬间的峰值不算稳态）：

```bash
PID=$(cat /var/www/jeecg-boot/app/jeecg-system-start.pid)
ps -o pid,rss,vsz,cmd -p "$PID"                                     # RSS 单位 KB，这才是真实占用
/usr/lib/jvm/java-17-openjdk-amd64/bin/jcmd "$PID" GC.heap_info
/usr/lib/jvm/java-17-openjdk-amd64/bin/jstat -gcutil "$PID" 5s       # 看 FGC 增长快不快
```

⚠️ 调小内存前要知道一个后果：`cmd_deploy` 健康检查失败会自动回滚，但**回滚重启用的是同一个
`JVM_OPTS`**。如果 512m 本身就撑不住，回滚那一次也会失败，脚本会报
`rollback failed as well`，服务处于停止状态——这时手动把 `JVM_OPTS` 调大，再执行
`APP_HOME=/var/www/jeecg-boot bash /var/www/jeecg-boot/deploy/deploy.sh start` 拉起即可。
---

## 5. 验证与回滚

首次跑通后，在 ECS 上确认：

```bash
APP_HOME=/var/www/jeecg-boot bash /var/www/jeecg-boot/deploy/deploy.sh status
tail -f /var/www/jeecg-boot/logs/console.log
ss -lntp 'sport = :5090'
```

线上出问题时：

```bash
APP_HOME=/var/www/jeecg-boot bash /var/www/jeecg-boot/deploy/deploy.sh rollback   # 回到上一个版本
```

流水线本身也支持基于「上一次成功部署的制品」重新部署一遍。

---

## 6. 常见问题

| 现象 | 原因 / 处理 |
| --- | --- |
| 部署任务返回非 0，但日志里没有任何报错 | 99% 是 `PACKAGE` 与云效「下载路径」不一致：`test -f` 在 `set -e` 下静默退出。用新版脚本（带 `echo ERROR`）就能看到具体路径 |
| `JDK 17+ is required ..., but found: openjdk version "1.8.0_xxx"` | 服务器默认 java 是 8。加 `export JAVA_BIN=/usr/lib/jvm/java-17-openjdk-amd64/bin/java`（路径按 `ls -l /usr/lib/jvm/` 为准），或装 Java 17 |
| `no java executable found` | 既没 `JAVA_BIN`/`JAVA_HOME`，`command -v java` 也为空，装 JRE 17 |
| `artifact not found at /var/www/jeecg-boot/incoming/package.tgz` | 云效下载路径没改；或制品名不是 `package.tgz` |
| `deploy/deploy.sh is missing from the artifact` | 「构建物上传 → 构建物路径」漏了 `deploy/deploy.sh` 这一行（只填了 jar）。报错下面打的 `ls -R` 里会只有 `jeecg-boot/...` |
| `jar is missing from the artifact` | 构建物路径里 jar 那一行不对（版本号变了、路径拼错），或「制品中包含打包路径的目录」没勾，解压出来少了 `jeecg-boot/...` 前缀 |
| `artifact is too small ... expected a Spring Boot fat jar` | 制品被截断或下载不完整，重跑流水线 |
| Maven 构建报 `程序包 org.jeecg.modules.demo.mock 不存在` | 测试类引用了已删除的 demo 模块。构建命令用 `-Dmaven.test.skip=true`（不是 `-DskipTests`） |
| Maven 报 jeecg 私库依赖找不到 | 加了 `deploy/maven-settings.xml` 或别的 `mirrorOf=*` 的 settings，会把私库请求转发到阿里云公共库。去掉 `-s` |
| 部署脚本报 `no jeecg-system-start*.jar found` | `JAR_PATH` 没传且自动查找没命中。先 `find / -name 'jeecg-system-start*.jar'` 确认位置，再 `export JAR_PATH=/实际/路径` |
| 健康检查一直超时 | 日志里那行 `last response:` 会直接告诉你是哪一类：`HTTP 000` = 端口还没监听（应用还在启动或直接崩了，去看 `logs/console.log`）；`HTTP 200, body: {"success":false,"code":500}` = 应用起来了但 Redis 读写出错（密码/白名单/database 号）；`HTTP 200, body: ...404...` = 接口路径写错。数据库连不上通常在启动阶段就抛异常 |
| 部署失败并自动回滚，但应用其实起来了 | 先看健康检查的 `last response`。如果 body 是 `"success":false`，多半是 Redis 配置问题——这正是把 HTTP 状态码和 `"success":true` 一起判断的原因 |
| `Access denied for user` | `application-prod.yml`（现在在 jar 里，即代码库）里的库账号密码不对，或 RDS 白名单没加 ECS 的私网 IP |
| 起了 1 分钟没起来就失败 | 应用首次启动慢（Flyway/Quartz/向量库初始化）。调大 `HEALTH_CHECK_TIMEOUT`（默认 300s 通常够） |
| `OutOfMemoryError: Java heap space` | 堆不够。按 4.5 把 `-Xmx` 加档（512m → 768m → 1024m）；`logs/` 里的 `.hprof` 能看出是谁占的 |
| `OutOfMemoryError: Metaspace` | `-XX:MaxMetaspaceSize` 设得太低（低于 256m 就会出事），调回 320m 以上 |
| `OutOfMemoryError: Direct buffer memory` | `-XX:MaxDirectMemorySize=96m` 太小（Redis / Netty 连接多时），加到 128~256m |
| 启动/运行很慢、内存也不高 | `-XX:TieredStopAtLevel=1` 只在 C1 编译，吞吐会低一些。在意速度就把这一项从 `JVM_OPTS` 里删掉 |
| `/jeecg-boot/doc.html`、`/jeecg-boot/druid` 公网可以直接打开 | 接口文档和 Druid 监控台没设防：`knife4j.production: false` + `knife4j.basic.enable: false`（上游默认都是 `true`），Druid 是 `admin/123456`。它们和 5090 一起暴露在公网，建议改回 `production: true` / `basic.enable: true` 并换掉 Druid 密码 |
| AI / 低代码相关的高危开关 | `jeecg.ai-rag.allow-sensitive-nodes: sql,stdio,code`、`jmreport.ai.autoTableEnabled: true`、`firewall.lowCodeMode: dev`、`firewall.enableLoginCaptcha: false` 都是测试期方便调试的设置，公网可访问时风险较高，正式对外前建议按注释里的建议收紧 |
| 部署成功但页面 404 / 上传失败 | 前端不在本流水线内，按第 7 节单独发布。接口 404 先查 nginx 的 `/jeecgboot` 前缀替换，上传/预览/消息不工作先查 `_app.config.js` 里的 `VITE_GLOB_DOMAIN_URL`。`jeecg.uploadType: local` 时确认 `jeecg.path.upload` 指向的目录存在且可写（当前是 `${user.home}/JeecgBoot/upFiles`，root 用户即 `/root/JeecgBoot/upFiles`） |
| 端口 5090 被占用 | 用 `ss -lntp 'sport = :5090'` 核对监听进程；不要停其他服务，如需换端口，同步调整 `application-prod.yml` 的 `server.port`（要重新发版）和流水线里的 `SERVER_PORT` |
| 想换内网 RDS / 改密码而**不想**发版 | 在 `/var/www/jeecg-boot/app/config/application-prod.yml` 里只写要覆盖的 key，然后 `deploy.sh restart`，临时生效；长期还是要改回代码库 |
| 服务器上手动 `status` 显示未运行 | 手动执行时没带 `APP_HOME=/var/www/jeecg-boot`，脚本去看了 `/opt/jeecg-boot` |

---

## 7. 前端（jeecg.aefree.com，手动部署）

后端在流水线里自动部署，前端 `jeecgboot-vue3` 手动构建 + 手动发布，发布目录固定为：

```
/var/www/jeecg-boot/jeecgboot_web/dist
```

nginx 配置模板已经在仓库里：`deploy/nginx/jeecg.aefree.com.conf`。

### 7.1 为什么单独给一个子域名

前端打包时 `VITE_PUBLIC_PATH=/`，也就是所有静态资源都按站点根路径引用
（`/js/xxx.js`、`/assets/xxx.css`），所以它**只能挂在域名的根路径上**，不能像
`admin-web` 那样挂在 `/management/` 这种子路径下；想挂子路径就必须改
`VITE_PUBLIC_PATH` 并重新构建。用子域名 `jeecg.aefree.com` 最省事，而且接口和静态资源
同源，前端不用处理跨域。

证书直接复用同一张 `*.aefree.com` 通配符证书（`STAR_aefree_com_integrated.crt` /
`STAR_aefree_com.key`），不用另外申请。

### 7.2 构建（Node 20.19+ / 22）

```bash
cd jeecgboot-vue3
pnpm install --frozen-lockfile
pnpm build
```

Vite 8 要求 Node ≥ 20.19，用 Node 22 最稳。构建完必须确认这两个文件存在：

```bash
ls -l dist/index.html dist/_app.config.js
```

`pnpm build` 的收尾动作是 `postBuild.ts`，它负责生成 `dist/_app.config.js`。如果
`dist/index.html` 里引用了 `_app.config.js` 而文件不存在（等于只跑了 `vite build`
没跑 `postBuild`，页面会白屏），说明构建没走完。

同理 `dist/sw.js` 是 PWA 插件在构建收尾时生成的。这两个文件**都不存在**、但
`dist/index.html` 已经存在，就是典型的「`vite build` 被 Ctrl-C 打断 / 中途失败」——
`vite build` 是把产物写进 `dist/` 的最后一步才写 HTML 的，而 `sw.js` 和
`_app.config.js` 更靠后。这时必须重跑完整的 `pnpm build`。

如果不想整包重构建（例如只想改运行时域名），可以单独补那一步：

```bash
npx esno ./build/script/postBuild.ts    # 只生成 / 刷新 dist/_app.config.js
```

它读的仍然是 `.env` + `.env.production`（`build/utils.ts` 的 `getConfFiles()`），
所以前提是这两个文件已经是你想要的最终值。

### 7.3 发布

```bash
rsync -av --delete dist/ root@<ecs>:/var/www/jeecg-boot/jeecgboot_web/dist/
```

`--delete` 用来清掉上一次构建残留的 hash 文件；但注意它会覆盖 `_app.config.js`（见 7.5）。

### 7.4 nginx

不需要新建文件：把 `deploy/nginx/jeecg.aefree.com.conf` 里那**两个 `server` 块整体追加**
到你现有 nginx 配置（写 `skillhub.aefree.com` 的那个文件）的末尾即可，原配置一行不动。

```bash
nginx -t && nginx -s reload
```

> 为什么不单独丢到 `conf.d/` 下：nginx 把「同一个端口的第一个 `server` 块」当作默认站点
> （`default_server`）。追加在原有配置的**末尾**，skillhub 依旧是 443 的默认站点，行为
> 完全不变；单独放一个新文件的话，`jeecg.*.conf` 按文件名排序可能排到 skillhub 前面，
> 把默认站点抢走。

新增的两个块做这四件事：

1. `jeecg.aefree.com` 走 443（复用上面的通配符证书），80 端口跳 443；
2. `root /var/www/jeecg-boot/jeecgboot_web/dist` + `try_files $uri $uri/ /index.html`，
   处理 SPA 刷新（刷新 `/dashboard` 不会 404）；
3. `location /jeecgboot` 反代到 `http://127.0.0.1:5090/jeecg-boot`；
4. 同一条 location 带 `Upgrade` / `Connection`，让 WebSocket 也能走通。

路径对应关系（前缀替换，**这是最容易配错的一处**）：

| 前端发出的请求 | nginx 处理后 | 后端收到 |
| --- | --- | --- |
| `/jeecgboot/sys/user/list` | 前缀 `/jeecgboot` → `/jeecg-boot` | `/jeecg-boot/sys/user/list` |
| `/jeecgboot/sys/common/upload` | 同上 | `/jeecg-boot/sys/common/upload` |
| `wss://jeecg.aefree.com/jeecgboot/websocket/1` | 同上 | `/jeecg-boot/websocket/1` |
| `/js/xxx-hash.js`、`/assets/*` | 直接读 dist，不走代理 | — |

前端引用的后端路径统一带 `/jeecgboot` 前缀（`VITE_GLOB_API_URL=/jeecgboot`），后端
context-path 却是 `/jeecg-boot`，中间的映射只能由 nginx 完成。

WebSocket 一共三个地址，都在 `/jeecgboot` 这一段里，所以一条 location 就够：
`/websocket/{userId}`（消息通知）、`/dragChannelSocket/{clientId}`（拖拽表单）、
`/vxeSocket/{userId}/{pageId}`（JVxeTable 在线协作）。**少配 `Upgrade` 头不会报错，
只会「消息不弹、表格不刷新」**，很难查，配完建议按 7.6 验一遍。

> 模板里**故意没有**加 `location /jeecg-boot`。积木报表 / 大屏 / 代码生成预览这类由后端
> 直接吐 HTML 的页面，里面引用的资源地址有可能按 context-path `/jeecg-boot/...` 写（不经过
> `/jeecgboot` 前缀）。万一真遇到「页面空白、控制台里 `/jeecg-boot/xxx` 404」，在 443 那个
> 块里补一段即可：
>
> ```nginx
> location /jeecg-boot {
>     proxy_pass http://127.0.0.1:5090;
>     proxy_redirect off;
>     proxy_set_header Host $host;
>     proxy_set_header X-Real-IP $remote_addr;
>     proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
>     proxy_set_header X-Forwarded-Proto $scheme;
> }
> ```
>
> 代价是接口文档 `/jeecg-boot/doc.html` 和 Druid 监控台 `/jeecg-boot/druid` 也会跟着公网
> 可访问（当前这两个地方都是免登录的），要加就先给它们加上密码保护。

### 7.5 运行时配置 `dist/_app.config.js`

`dist/_app.config.js` 生成的是 `window.__PRODUCTION__JEECGBOOT_PRO__CONF__`，生产环境
前端所有 `VITE_GLOB_*` 都从这个 window 变量读（`getAppEnvConfig()`），所以**改它不用
重新构建**，改完刷新页面就生效；但每次发版都会被覆盖，长期修改要回到 `.env.production`
重新构建。

仓库里的 `.env.production` 已按这个域名改好：

```ini
VITE_GLOB_API_URL=/jeecgboot
VITE_GLOB_DOMAIN_URL=https://jeecg.aefree.com/jeecgboot
```

`VITE_GLOB_DOMAIN_URL` 必须是 **http(s) 开头的绝对地址**，它同时被用于：

- 文件上传 `${VITE_GLOB_DOMAIN_URL}/sys/common/upload`；
- 文件访问 `${VITE_GLOB_DOMAIN_URL}/sys/common/static/**`；
- 三个 WebSocket：代码里是 `VITE_GLOB_DOMAIN_URL.replace('https://', 'wss://')` 再拼路径。

最后一条决定了它不能写成相对路径：写 `/jeecgboot` 的话
`new WebSocket('/jeecgboot/websocket/1')` 会直接抛错（WebSocket 不接受相对地址）。
原来的值 `http://127.0.0.1:8080/jeecg-boot` 是本地开发用的，放到线上会让上传、文件预览、
消息通道全指向访问者自己的 localhost。

### 7.6 发版后自检

```bash
# 页面是否 200，且入口脚本能拿到
curl -sI https://jeecg.aefree.com/ | head -n 1
curl -s https://jeecg.aefree.com/ | grep -oE '/js/index-[a-zA-Z0-9]+\.js' | head -n 3

# 运行时配置里的域名对不对
curl -s https://jeecg.aefree.com/_app.config.js | tr ',' '\n' | grep -E 'API_URL|DOMAIN_URL'

# 接口反代是否通（这个接口匿名可访问，返回 JSON 即正常）
curl -s -o /dev/null -w '%{http_code}\n' https://jeecg.aefree.com/jeecgboot/sys/randomImage/x
```

排障口径：

| 现象 | 原因 |
| --- | --- |
| 控制台报 `GET /_app.config.js ... 404`，紧接着 `Cannot destructure property 'VITE_GLOB_APP_TITLE' of ... as it is undefined` | 发布目录里缺 `dist/_app.config.js`：`vite build` 跑到了、收尾的 `postBuild.ts` 没跑（构建被中断）。重跑 `pnpm build`，或单独执行 `npx esno ./build/script/postBuild.ts` 补出该文件后单独传到服务器 |
| 控制台报 `Failed to register a ServiceWorker ... /sw.js 404` | 同理缺 `dist/sw.js`（PWA 插件在构建收尾生成）。不影响功能，重跑完整 `pnpm build` 即消失 |
| 页面能开但接口全 404 | `/jeecgboot` 那段前缀替换写错，或 `VITE_GLOB_API_URL` 不对 |
| 上传失败、图片预览打不开 | `_app.config.js` 里的 `VITE_GLOB_DOMAIN_URL` 不对（改完要清缓存刷新） |
| 消息不弹、JVxeTable 不刷新 | WebSocket 没走通：缺 `Upgrade` 头，或缺 `proxy_http_version 1.1` |
| 刷新页面 404 | 少了 `try_files $uri $uri/ /index.html` |
| 发版后页面还是旧内容 | `index.html` / `_app.config.js` / `sw.js` 被缓存了（模板里已给这三个文件加了 `Cache-Control: no-store`） |
