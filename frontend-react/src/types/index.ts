/** 领域类型：与后端 JSON 一一对应 */
export interface CurrentUser {
  user: string
  displayName?: string
  groups: string[]
  tenant: string
  admin?: boolean
  anonymous?: boolean
  gender?: string
  phone?: string
  avatar?: string
}

export interface MenuItem {
  code?: string
  name: string
  href: string
  permissions: string[]
  allowed: boolean
  icon?: string
  group?: string
}

export interface NavGroup { code: string; name: string; order?: number }

export interface RoleItem {
  role: string
  name: string
  permissions: string[]
  builtin?: boolean
  description?: string
}

export interface PermissionNode {
  code: string
  name: string
  nodeType: 'directory' | 'menu' | 'btn'
  module: string
  description: string
  builtin: boolean
  parentCode: string
  routePath: string
  orderNum: number
  icon?: string
  retired?: boolean
}

export interface PermissionsResponse {
  user: string
  displayName?: string
  groups: string[]
  tenant: string
  permissions: string[]
  allPermissions: string[]
  /** 角色码 → 中文名（所有登录用户可拿，仅用于显示） */
  roleNames?: Record<string, string>
  roleMatrix: RoleItem[]
  menus: MenuItem[]
  navGroups: NavGroup[]
  admin: boolean
  anonymous?: boolean
}

export interface LoginResult {
  accessToken: string
  refreshToken: string
  user: string
  displayName?: string
  groups?: string[]
  tenant: string
}

export class AppError extends Error {
  constructor(message: string, public readonly status?: number) {
    super(message)
    this.name = 'AppError'
  }
}

export interface DocItem {
  fileName: string
  chunks: number
  chars?: number
  ownerUser?: string
  tenantId?: string
  uploadedAt?: string
  visibleSubtree?: boolean
  department?: string
}

export interface SessionItem { id: string; title: string; updatedAt?: number }

/** 单次模型调用用量：后端 done 事件的 usage 字段 */
export interface UsageInfo {
  promptTokens?: number
  completionTokens?: number
  totalTokens?: number
  model?: string
  durationMs?: number
  [key: string]: unknown
}

/** 引用片段：检索命中的原文位置 */
export interface CiteSource {
  fileName?: string
  chunkIndex?: number
  preview?: string
  [key: string]: unknown
}

/** 后端 chat/history 返回的单条消息 */
export interface HistoryMessage {
  role: string
  content: string
  sources?: CiteSource[]
  usage?: UsageInfo
  id?: string
  parentId?: string
  ts?: string | number
  /** 本轮附带图片的文件名（后端随提问落库）；有条目说明这一轮确实带了图 */
  images?: string[]
}

export interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
  sources?: CiteSource[]
  streaming?: boolean
  id?: string
  /** 模型按专用标记块输出的推荐追问（不靠正则猜正文问句） */
  suggestions?: string[]
  /** 本轮附带的图片 data URL（多模态问答，仅本地展示不落库） */
  images?: string[]
  /** 图片文件名：聊天框按此显示 chip，与输入框一致（历史消息无此字段则显示"图片N"） */
  imageNames?: string[]
}

/** 当前用户上下文窗口偏好出参（后端 ContextWindowVO） */
export interface ContextWindowVO {
  /** 当前生效的窗口 tokens；未设置时为系统默认 128000 */
  contextWindow: number
  /** 可选窗口档位 tokens，来自模型设置 */
  contextWindows: number[]
  /** 是否尚未设置用户偏好、走系统默认值 */
  defaulted: boolean
}
