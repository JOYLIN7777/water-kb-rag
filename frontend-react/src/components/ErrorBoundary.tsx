import React from 'react'
import { logger } from '../lib/logger'

/**
 * 顶层错误边界：任一组件渲染抛错时不再整页白屏，
 * 给出可恢复的错误页（刷新 / 回首页），并把错误留在控制台便于排查。
 */
export default class ErrorBoundary extends React.Component<
    { children: React.ReactNode },
    { error: Error | null }
> {
    state = { error: null as Error | null }

    static getDerivedStateFromError(error: Error) {
        return { error }
    }

    componentDidCatch(error: Error, info: React.ErrorInfo) {
        logger.error('页面渲染异常：', error, info.componentStack)
    }

    render() {
        const { error } = this.state
        if (!error) return this.props.children
        return (
            <div style={{
                minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center',
                background: '#f5f7fb', color: '#1f2937', fontFamily: 'inherit'
            }}>
                <div style={{
                    maxWidth: 460, padding: '32px 36px', background: '#fff', borderRadius: 12,
                    boxShadow: '0 4px 20px rgba(20,40,80,.08)', textAlign: 'center'
                }}>
                    <div style={{ fontSize: 40, marginBottom: 12 }}>⚠️</div>
                    <h2 style={{ fontSize: 18, margin: '0 0 10px' }}>页面出了点问题</h2>
                    <p style={{ fontSize: 13, color: '#6b7280', lineHeight: 1.7, margin: '0 0 20px' }}>
                        内容暂时无法显示。可以先刷新重试；如果反复出现，请联系管理员并提供下面的错误信息。
                    </p>
                    <pre style={{
                        fontSize: 11, color: '#9ca3af', background: '#f9fafb', padding: 10,
                        borderRadius: 6, textAlign: 'left', whiteSpace: 'pre-wrap', wordBreak: 'break-all',
                        maxHeight: 100, overflow: 'auto', margin: '0 0 20px'
                    }}>{error.message}</pre>
                    <div style={{ display: 'flex', gap: 10, justifyContent: 'center' }}>
                        <button className="btn primary-btn" onClick={() => location.reload()}>刷新页面</button>
                        <button className="btn" onClick={() => { location.href = '/index.html' }}>回到首页</button>
                    </div>
                </div>
            </div>
        )
    }
}
