/**
 * 前端统一日志出口：生产环境只保留 warn/error，接入错误上报时改这一处。
 */

const isDev = import.meta.env.DEV

export type LogLevel = 'debug' | 'info' | 'warn' | 'error'

type Reporter = (level: LogLevel, args: unknown[]) => void

let reporter: Reporter | null = null

/**
 * 注册错误上报器（如 Sentry），传 null 取消。
 */
export function setLogReporter(fn: Reporter | null): void {
  reporter = fn
}

function emit(level: LogLevel, args: unknown[]): void {
  if (!isDev && level === 'debug') return
  if (reporter) {
    reporter(level, args)
    return
  }
  if (level === 'error') {
    console.error(...args)
  } else if (level === 'warn') {
    console.warn(...args)
  } else if (level === 'info') {
    console.info(...args)
  } else {
    console.debug(...args)
  }
}

/**
 * 日志入口。
 */
export const logger = {
  debug: (...args: unknown[]) => emit('debug', args),
  info: (...args: unknown[]) => emit('info', args),
  warn: (...args: unknown[]) => emit('warn', args),
  error: (...args: unknown[]) => emit('error', args),
}
