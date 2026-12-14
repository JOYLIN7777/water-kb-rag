/** 后端接口封装：按业务域分组的方法集合。 */
import { http } from './http'
import { getAccess, ensureFresh } from './auth'
import { AppError } from '@/types'

export interface StreamEvent { event: string; data: string }

/** SSE 流式问答：fetch + ReadableStream 解析。
 *  modelId 可选：传入则本次回答用指定模型，不传用服务端默认模型。 */
export async function streamChat(
  sessionId: string,
  question: string,
  onEvent: (event: string, data: string) => void,
  signal?: AbortSignal,
  modelId?: number | null,
  images?: string[],
  imageNames?: string[],
  displayQuestion?: string
): Promise<boolean> {
  const r = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    // displayQuestion 是输入框原文（含图片位置占位符），后端只用来落库还原图片位置，
    // 不参与检索与提示词；imageNames 用来让刷新后的聊天框显示与输入框一致的文件名。
    body: JSON.stringify({
      sessionId, question, modelId: modelId || undefined,
      images: images?.length ? images : undefined,
      imageNames: imageNames?.length ? imageNames : undefined,
      displayQuestion: displayQuestion || undefined
    }),
    signal
  })
  if (!r.ok) {
    let m = '请求失败'
    try { m = (await r.json() as { message?: string }).message || m } catch { /* 非JSON */ }
    // 401 用中文友好提示，屏蔽后端英文技术文案
    throw new AppError(r.status === 401 ? '登录已过期，请重新登录' : m, r.status)
  }
  if (!r.body) throw new AppError('浏览器不支持流式响应')
  const reader = r.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let sawDone = false
  // 事件块解析抽出来：正常流和流尾残留 buffer 共用，避免最后一段丢事件
  const flushBlocks = () => {
    let i: number
    while ((i = buffer.indexOf('\n\n')) !== -1) {
      const block = buffer.slice(0, i)
      buffer = buffer.slice(i + 2)
      let event = 'message'
      const dataLines: string[] = []
      for (const line of block.split('\n')) {
        if (line.startsWith('event:')) event = line.slice(6).trim()
        else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
      }
      if (dataLines.length) { if (event === 'done') sawDone = true; onEvent(event, dataLines.join('\n')) }
    }
  }
  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n')
    flushBlocks()
  }
  // 流结束：flush decoder 尾部字节（跨 chunk 截断的多字节字符）+ 残留事件块
  buffer += decoder.decode().replace(/\r\n/g, '\n')
  flushBlocks()
  // 剩余不足一个完整块：按最后一个事件处理（后端可能不以 \n\n 结尾）
  if (buffer.trim()) {
    const dataLines: string[] = []
    for (const line of buffer.split('\n')) {
      if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
    }
    if (dataLines.length) { if (buffer.includes('event: done')) sawDone = true; onEvent('message', dataLines.join('\n')) }
  }
  return sawDone
}

/** 上传（XHR 进度），includeSubtree 决定是否下发子树。 */
export function uploadDocument(
  file: File,
  onProgress?: (percent: number) => void,
  includeSubtree = false
): Promise<{ fileName: string; chunks: number; chars: number }> {
  return new Promise((resolve, reject) => {
    const form = new FormData()
    form.append('file', file)
    if (includeSubtree) form.append('includeSubtree', 'true')
    // XHR 不经过 fetch 的鉴权补丁，必须自己带 token，否则后端返回 Login required
    // 并发上传时后端 embedding 可能触发 DashScope 限流（429），退避重试最多 2 次
    const MAX_RETRY = 2
    const doUpload = (attempt: number) => {
      const xhr = new XMLHttpRequest()
      xhr.open('POST', '/api/docs/upload')
      const token = getAccess()
      if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
      xhr.upload.onprogress = e => {
        if (e.lengthComputable && onProgress) onProgress(Math.round(e.loaded / e.total * 100))
      }
      xhr.onload = async () => {
        if (xhr.status >= 200 && xhr.status < 300) {
          try { resolve(JSON.parse(xhr.responseText)) }
          catch { reject(new AppError('服务返回了无法识别的结果')) }
          return
        }
        // 令牌过期：静默续期后重试一次（不占用限流重试次数）
        if (xhr.status === 401 && attempt === 0 && await ensureFresh()) {
          doUpload(attempt + 1)
          return
        }
        // 429/503 限流或服务端临时不可用：指数退避后重试
        if ((xhr.status === 429 || xhr.status === 503) && attempt < MAX_RETRY) {
          await new Promise(r => setTimeout(r, 800 * (attempt + 1)))
          doUpload(attempt + 1)
          return
        }
        let m = xhr.status === 429 ? '服务繁忙，请稍后重试' : '上传失败，请稍后重试'
        try { m = (JSON.parse(xhr.responseText).message as string) || m } catch { /* 非JSON */ }
        reject(new AppError(m, xhr.status))
      }
      xhr.onerror = () => reject(new AppError('网络连接失败'))
      xhr.send(form)
    }
    doUpload(0)
  })
}

export const authApi = {
  login: (username: string, password: string, encrypted: boolean, encryptedPassword?: string) =>
    http.post<Record<string, unknown>>('/api/auth/login', {
      username, password: encrypted ? encryptedPassword : password, encrypted
    }),
  permissions: () => http.get<import('@/types').PermissionsResponse>('/api/auth/permissions'),
  changePassword: (body: unknown) => http.post('/api/auth/change-password', body)
}


export const chatApi = {
  /** 首屏拉会话清单（消息由 history 按需加载，避免一次灌入全部历史） */
  bootstrap: () => http.get<import('@/types').SessionItem[]>('/api/chat/bootstrap'),
  sessions: () => http.get<import('@/types').SessionItem[]>('/api/chat/sessions'),
  history: (id: string) => http.get<import('@/types').HistoryMessage[]>(
    `/api/chat/history?sessionId=${encodeURIComponent(id)}`),
  createSession: (sessionId: string, title = '') =>
    http.post('/api/chat/sessions', { sessionId, title }),
  clearSession: (id: string) => http.delete(`/api/chat/sessions/${encodeURIComponent(id)}`),
  suggestions: (refresh = false) => http.get<string[]>('/api/chat/suggestions?refresh=' + (refresh ? 'true' : 'false')),
  /** 指定模型下当前用户的窗口偏好及可选档位（用户与模型双重隔离） */
  myContextWindow: (modelId?: number | null) =>
    http.get<import('@/types').ContextWindowVO>(
      '/api/chat/my-context-window' + (modelId ? '?modelId=' + modelId : '')),
  /** 保存当前用户在指定模型下的窗口偏好，只能选该模型的档位 */
  updateMyContextWindow: (contextWindow: number, modelId?: number | null) =>
    http.put<import('@/types').ContextWindowVO>('/api/chat/my-context-window', { contextWindow, modelId })
}

export const docApi = {
  list: () => http.get<import('@/types').DocItem[]>('/api/docs/list'),
  formats: () => http.get<{ extensions: string[]; maxFileSizeBytes: number }>('/api/docs/formats'),
  chunks: (fileName: string) => http.get<unknown[]>(`/api/docs/chunks?fileName=${encodeURIComponent(fileName)}`)
}

export const searchApi = {
  compare: (q: string) => http.get<Record<string, unknown>>(`/api/search/compare?q=${encodeURIComponent(q)}`),
  health: () => http.get<{ healthy: boolean }>('/api/search/health')
}

export const usageApi = {
  summary: () => http.get<Record<string, unknown>>('/api/usage/summary'),
  records: (scope = '') => http.get<unknown[]>(`/api/usage/records?scope=${encodeURIComponent(scope)}`)
}

export const modelApi = {
  list: () => http.get<Array<Record<string, unknown>>>('/api/models'),
  create: (body: unknown) => http.post('/api/models', body),
  update: (id: number, body: unknown) => http.put(`/api/models/${id}`, body),
  updateContextWindow: (id: number, contextWindow: number) =>
    http.put(`/api/models/${id}/context-window`, { contextWindow }),
  remove: (id: number) => http.delete(`/api/models/${id}`),
  activate: (id: number) => http.post(`/api/models/${id}/activate`),
  test: (id: number) => http.post(`/api/models/${id}/test`),
  testDraft: (body: unknown) => http.post('/api/models/test', body)
}

export const promptApi = {
  get: () => http.get<Record<string, { content: string; customized: boolean; location: string }>>('/api/prompts'),
  save: (content: string) => http.put('/api/prompts', { rag: content }),
  reset: () => http.put('/api/prompts/reset', { key: 'rag' })
}

/** 用户个人记忆：问答中让助手记住的要求 */
export interface UserMemory { id: number; content: string; createdAt: string }
export const memoryApi = {
  list: () => http.get<UserMemory[]>('/api/chat/memory'),
  add: (content: string) => http.post<{ success: boolean; message: string }>('/api/chat/memory', { content }),
  update: (id: number, content: string) => http.put<{ success: boolean }>(`/api/chat/memory/${id}`, { content }),
  remove: (id: number) => http.delete<{ success: boolean }>(`/api/chat/memory/${id}`)
}

export const adminApi = {
  users: (params?: string) => http.get<Array<Record<string, unknown>>>('/api/admin/users' + (params || '')),
  createUser: (body: unknown) => http.post('/api/admin/users', body),
  updateUser: (username: string, body: unknown) => http.put(`/api/admin/users/${encodeURIComponent(username)}`, body),
  deleteUser: (username: string) => http.delete(`/api/admin/users/${encodeURIComponent(username)}`),
  resetPassword: (username: string, body: unknown) => http.post(`/api/admin/users/${encodeURIComponent(username)}/reset-password`, body),
  passwordResets: () => http.get<unknown[]>('/api/admin/password-resets'),
  approveReset: (id: string) => http.post(`/api/admin/password-resets/${encodeURIComponent(id)}/approve`),
  rejectReset: (id: string) => http.post(`/api/admin/password-resets/${encodeURIComponent(id)}/reject`),

  orgs: () => http.get<Array<Record<string, unknown>>>('/api/orgs'),
  createOrg: (body: unknown) => http.post('/api/admin/orgs', body),
  updateOrg: (key: string, body: unknown) => http.put(`/api/admin/orgs/${encodeURIComponent(key)}`, body),
  deleteOrg: (key: string) => http.delete(`/api/admin/orgs/${encodeURIComponent(key)}`),

  roles: () => http.get<import('@/types').RoleItem[]>('/api/admin/roles'),
  setRolePermissions: (role: string, permissions: string[], roleName?: string) =>
    http.put(`/api/admin/roles/${encodeURIComponent(role)}/permissions`, { permissions, roleName }),
  deleteRole: (role: string) => http.delete(`/api/admin/roles/${encodeURIComponent(role)}`),
  createRole: (body: unknown) => http.post('/api/admin/roles', body),

  perms: () => http.get<import('@/types').PermissionNode[]>('/api/admin/perms'),
  createPerm: (body: unknown) => http.post('/api/admin/perms', body),
  updatePerm: (code: string, body: unknown) => http.put(`/api/admin/perms/${encodeURIComponent(code)}`, body),
  deletePerm: (code: string) => http.delete(`/api/admin/perms/${encodeURIComponent(code)}`),
  syncPerms: (items: unknown[]) => http.post('/api/admin/perms/sync', items),
  usedCodes: () => http.get<string[]>('/api/admin/perms/used-codes'),
  unusedCodes: () => http.get<Array<{ code: string; name: string; sources: string[] }>>('/api/admin/perms/unused-codes'),

  loginLogs: (limit = 500) => http.get<unknown[]>(`/api/admin/login-logs?limit=${limit}`),
  auditLogs: (limit = 500) => http.get<unknown[]>(`/api/audit/logs?limit=${limit}`),
  exportLogs: (type: string) => http.get<Blob>(`/api/audit/logs/export?type=${encodeURIComponent(type)}`)
}
