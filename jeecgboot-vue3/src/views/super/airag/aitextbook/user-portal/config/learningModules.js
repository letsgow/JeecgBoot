/**
 * 学习模块清单 —— 前端唯一事实来源
 *
 * 有三处需要「模块」这个概念，且必须永远一致，所以集中在这里：
 *   1. 首页 HomeView 的模块卡片（图标/配色/路由）
 *   2. 用户管理 UserAdminView 里管理员勾选的「可见模块」
 *   3. 路由守卫（route name → 模块 id），防止直接敲 URL 绕过勾选
 *
 * 关键概念：**权限组（permissionGroup）** 与 **模块 id（id）** 不是一回事。
 * 卡片 id 是「书里 modules.json 的开关粒度」——同一功能在不同书里可能登记成
 * 不同 id（例如《测试书-仅对话》同时启用了 real-dialogue-type1 / -type2），
 * 但管理员眼里它们就是「实景对话」一个开关。所以：
 *   - id            : 卡片/配置粒度，与 bookData/*\/modules.json 里的值一一对应
 *   - permissionGroup: 管理端勾选与权限判断的粒度，多个 id 可归到同一组
 *
 * 配置里出现新模块时，务必补 permissionGroup 与 routeNames，
 * 否则它会落到「不可管理」分支（默认放行），勾选框里也看不到。
 */
import {
  RobotOutlined,
  BookOutlined,
  ShareAltOutlined,
  EditOutlined,
  CustomerServiceOutlined,
  HeartOutlined,
  SearchOutlined,
  FileTextOutlined,
  CloudUploadOutlined,
  FileOutlined,
  CreditCardOutlined,
  PlayCircleOutlined,
  CommentOutlined,
  BulbOutlined
} from '@ant-design/icons-vue'

/**
 * 全部模块卡片。
 *
 * @typedef {object} LearningModule
 * @property {string} id              卡片 id（= modules.json 里的开关名）
 * @property {string} title           卡片标题
 * @property {string} description     卡片副标题
 * @property {string} [permissionGroup] 权限组 id；省略时等于 id
 * @property {string[]} routeNames    归属这个模块的路由 name（含详情页）
 * @property {boolean} [manageable]   是否出现在管理端勾选框里（默认 true）
 * @property {boolean} [hidden]       首页是否隐藏（开发中的功能）
 * @property {boolean} [enabled]      是否可用；false 显示「敬请期待」
 */
export const LEARNING_MODULES = [
  {
    id: 'self-learning',
    title: 'AI伴学',
    description: '学不懂，问AI',
    iconComponent: RobotOutlined,
    iconBg: '#8B5CF6',
    theme: 'purple',
    enabled: true,
    route: '/chat',
    routeNames: ['Chat']
  },
  {
    id: 'guided-learning',
    title: 'AI导学',
    description: 'AI问，你来答',
    iconComponent: BookOutlined,
    iconBg: '#EF4444',
    theme: 'red',
    enabled: true,
    route: '/guided',
    routeNames: ['GuidedLearning']
  },
  {
    id: 'knowledge-cards',
    title: 'AI知识提炼',
    description: '提炼重难点  把厚书读薄',
    iconComponent: FileTextOutlined,
    iconBg: '#06B6D4',
    theme: 'cyan',
    enabled: true,
    route: '/textbook-portal/knowledge-cards',
    routeNames: ['KnowledgeCards']
  },
  {
    id: 'knowledge-graph',
    title: 'AI知识图谱',
    description: '帮你梳理知识脉络',
    iconComponent: ShareAltOutlined,
    iconBg: '#3B82F6',
    theme: 'blue',
    enabled: true,
    route: '/textbook-portal/knowledge-graph',
    routeNames: ['KnowledgeGraph']
  },
  {
    id: 'unit-graph',
    title: '知识图谱',
    description: '查看知识体系',
    iconComponent: ShareAltOutlined,
    iconBg: '#10B981',
    theme: 'green',
    enabled: true,
    route: '/unit-graph',
    routeNames: ['UnitGraph']
  },
  {
    id: 'wordlist',
    title: '单词表',
    description: '单元单词表学习',
    iconComponent: FileTextOutlined,
    iconBg: '#F59E0B',
    theme: 'orange',
    enabled: true,
    route: '/wordlist',
    // 单词记忆没有独立卡片，但它属于「背单词」这件事：单词表关掉就不该还能进记忆页
    routeNames: ['Wordlist', 'WordMemory']
  },
  {
    id: 'notebook',
    title: '学习笔记',
    description: '单元学习笔记和知识点',
    iconComponent: BookOutlined,
    iconBg: '#EC4899',
    theme: 'pink',
    enabled: true,
    route: '/notebook',
    routeNames: ['Notebook']
  },
  {
    id: 'scenario',
    title: '场景练习',
    description: '互动场景练习，实战应用',
    iconComponent: PlayCircleOutlined,
    iconBg: '#10B981',
    theme: 'green',
    enabled: true,
    route: '/scenario',
    routeNames: ['Scenario']
  },
  {
    id: 'real-dialogue',
    title: '实景对话',
    description: '真实场景下的对话模拟',
    iconComponent: CommentOutlined,
    iconBg: '#10B981',
    theme: 'green',
    enabled: true,
    route: '/real-dialogue',
    routeNames: [
      'RealDialogue',
      'RealDialogueDetail',
      'RealDialogueDetailNewType1',
      'RealDialogueDetailNewType2'
    ]
  },
  {
    // 老书用 type1 表示同一功能的另一套详情页，管理端归到同一个「实景对话」开关
    id: 'real-dialogue-type1',
    permissionGroup: 'real-dialogue',
    title: '实景对话',
    description: '真实场景下的对话模拟',
    iconComponent: CommentOutlined,
    iconBg: '#10B981',
    theme: 'green',
    enabled: true,
    route: '/real-dialogue',
    routeNames: []
  },
  {
    id: 'real-dialogue-type2',
    permissionGroup: 'real-dialogue',
    title: '实景对话',
    description: '真实场景下的对话模拟',
    iconComponent: CommentOutlined,
    iconBg: '#10B981',
    theme: 'green',
    enabled: true,
    route: '/real-dialogue',
    routeNames: []
  },
  {
    id: 'xmind-parser',
    title: '解析超星知识图谱',
    description: '上传XMind文件，解析生成JSON格式知识图谱',
    iconComponent: CloudUploadOutlined,
    iconBg: '#722ED1',
    theme: 'purple',
    enabled: true,
    hidden: true,
    manageable: false, // 编辑器工具，不是给学生/老师的学习模块
    route: '/xmind-parser',
    routeNames: ['XMindParser']
  },
  {
    id: 'self-assessment',
    title: '自主评测',
    description: '智能测评系统，检验学习成果',
    iconComponent: EditOutlined,
    iconBg: '#F59E0B',
    theme: 'orange',
    enabled: true,
    hidden: true,
    manageable: false, // 功能未落地（无路由）
    route: '/assessment',
    routeNames: []
  },
  {
    id: 'podcast',
    title: 'AI教材播客',
    description: '听播客，体验不一样的学习',
    iconComponent: CustomerServiceOutlined,
    iconBg: '#10B981',
    theme: 'green',
    enabled: true,
    route: '/textbook-portal/podcast',
    routeNames: ['Podcast', 'PodcastDetail']
  },
  {
    id: 'ideological',
    title: 'AI课程思政',
    description: '课程提炼思政，思政融于教学',
    iconComponent: HeartOutlined,
    iconBg: '#EC4899',
    theme: 'pink',
    enabled: true,
    route: '/textbook-portal/ideological',
    routeNames: ['IdeologicalEducation']
  },
  {
    id: 'knowledge-points',
    title: 'AI导学提问知识点',
    description: '导学提问，查看知识点(KP)',
    iconComponent: BulbOutlined,
    iconBg: '#6366F1',
    theme: 'purple',
    enabled: true,
    route: '/textbook-portal/kp',
    routeNames: ['KnowledgePoints']
  },
  {
    id: 'ai-search-fragments',
    title: 'AI搜学习碎片',
    description: '智能搜索和整理学习资料片段',
    iconComponent: SearchOutlined,
    iconBg: '#8B5A2B',
    theme: 'brown',
    enabled: true,
    hidden: true,
    manageable: false, // 功能未落地（无路由）
    route: '/ai-search',
    routeNames: []
  },
  {
    id: 'ai-courseware',
    title: 'AI课件',
    description: '课件素材库，备课有助力',
    iconComponent: FileOutlined,
    iconBg: '#3B82F6',
    theme: 'blue',
    enabled: true,
    route: '/ai-courseware',
    routeNames: ['AICourseware']
  },
  {
    id: 'flash-cards',
    title: '知识闪卡',
    description: '通过闪卡快速记忆核心知识点',
    iconComponent: CreditCardOutlined,
    iconBg: '#F59E0B',
    theme: 'orange',
    enabled: false,
    hidden: true,
    manageable: false, // 未上线，勾了也看不见，先不放进管理端免得误会
    route: '/flash-cards',
    routeNames: ['FlashCards']
  }
]

/** 某个模块卡片实际生效的权限组 id */
export function getPermissionGroup(moduleOrId) {
  if (!moduleOrId) return ''
  if (typeof moduleOrId === 'string') {
    const hit = LEARNING_MODULES.find((m) => m.id === moduleOrId)
    return hit ? hit.permissionGroup || hit.id : moduleOrId
  }
  return moduleOrId.permissionGroup || moduleOrId.id
}

/**
 * 管理端可勾选的权限组（按 LEARNING_MODULES 里首次出现的顺序去重）。
 * 只收 manageable !== false 的模块。
 */
export const MODULE_PERMISSION_GROUPS = (() => {
  const seen = new Set()
  const groups = []
  for (const module of LEARNING_MODULES) {
    if (module.manageable === false) continue
    const group = getPermissionGroup(module)
    if (!group || seen.has(group)) continue
    seen.add(group)
    groups.push({
      id: group,
      title: module.title,
      description: module.description || ''
    })
  }
  return groups
})()

/** 受模块权限管控的权限组 id 集合；不在集合里的模块视为「不做权限管控」 */
const MANAGEABLE_GROUP_IDS = new Set(MODULE_PERMISSION_GROUPS.map((g) => g.id))

/** 该模块是否受账号模块权限管控（开发工具类不参与，免得勾选把内部页面锁死） */
export function isPermissionManagedModule(moduleOrId) {
  const group = getPermissionGroup(moduleOrId)
  return MANAGEABLE_GROUP_IDS.has(group)
}

/**
 * 纯函数版权限判断：给定一份权限列表，某个模块能不能看。
 * store 里的 canAccessModule 在这里之上再加「登录态 / 管理员直通」两层。
 *
 * 规则：
 *   - 不受管控的模块（XMind 编辑器等）→ 放行
 *   - 列表缺省（null/undefined）→ 按 ['*'] 处理：拿不到字段绝不能把账号看成空白
 *   - '*' → 全部放行
 *   - 命中权限组 id 或模块 id（别名）→ 放行
 *
 * @param {string} moduleOrId 模块卡片 id 或权限组 id
 * @param {string[]|null|undefined} allowedModules 账号的 allowedModules
 */
export function isModuleAllowedByList(moduleOrId, allowedModules) {
  if (!isPermissionManagedModule(moduleOrId)) return true
  const list = Array.isArray(allowedModules) ? allowedModules : ['*']
  if (list.includes('*')) return true
  const group = getPermissionGroup(moduleOrId)
  // 列表里可能存的是权限组 id，也可能是该组下任一卡片 id（历史脏数据都能认）
  return list.some((id) => getPermissionGroup(id) === group)
}

/** 权限组标题，用于提示文案 */
export function getModuleGroupTitle(moduleOrId) {
  const group = getPermissionGroup(moduleOrId)
  const hit = MODULE_PERMISSION_GROUPS.find((g) => g.id === group)
  return hit ? hit.title : group
}

/** 路由 name → 权限组 id（路由守卫用）；不映射的路由返回空串 = 不做模块校验 */
export const MODULE_BY_ROUTE_NAME = (() => {
  const map = {}
  for (const module of LEARNING_MODULES) {
    const group = getPermissionGroup(module)
    for (const name of module.routeNames || []) {
      // 先到先得：real-dialogue-type1/2 这类别名卡片不该覆盖掉主卡片的归属
      if (!map[name]) map[name] = group
    }
  }
  return map
})()

export function getModuleGroupByRouteName(routeName) {
  return MODULE_BY_ROUTE_NAME[routeName] || ''
}

export default LEARNING_MODULES
