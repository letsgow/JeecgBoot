export enum PageEnum {
  // basic login path
  BASE_LOGIN = '/login',
  // basic home path（默认首页指向 AI 助手；实际落点以后端 sys_role_index 配置的 homePath 为准）
  BASE_HOME = '/ai',
  // error page path
  ERROR_PAGE = '/exception',
  // error log page path
  ERROR_LOG_PAGE = '/error-log/list',
  // auth2登录路由路径
  OAUTH2_LOGIN_PAGE_PATH = '/oauth2-app/login',
  //文件路由
  SYS_FILES_PATH = '/file/share',
  // 邮件中的跳转地址
  TOKEN_LOGIN = '/tokenLogin'
}
