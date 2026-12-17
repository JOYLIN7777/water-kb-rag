/// <reference types="vitest/config" />
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { fileURLToPath, URL } from 'node:url'

/**
 * 把 CSS <link> 提到所有 <script> 之前。
 * Vite 默认把 module script 放在 stylesheet link 前面，浏览器先执行脚本渲染 DOM、
 * 样式还没到 → 页面闪一下无样式（FOUC）。构建后重排一次即可根治。
 */
function hoistStylesheet() {
  return {
    name: 'hoist-stylesheet',
    enforce: 'post' as const,
    transformIndexHtml: {
      order: 'post' as const,
      handler(html: string) {
        const links = html.match(/[ \t]*<link[^>]*rel="stylesheet"[^>]*>\n?/g) || []
        if (!links.length) return html
        let out = html
        links.forEach(link => { out = out.replace(link, '') })
        // 插到第一个 <script> 之前；没有 script 就放 </head> 前
        const firstScript = out.indexOf('<script')
        // 内联关键样式：CSS 文件到达前先垫上背景色，避免白屏一闪
        const critical = '<style>html,body{margin:0;height:100%;background:#f5f7fb}#root{min-height:100vh}</style>\n'
        const inject = critical + links.join('')
        if (firstScript >= 0) out = out.slice(0, firstScript) + inject + out.slice(firstScript)
        else out = out.replace('</head>', inject + '</head>')
        return out
      }
    }
  }
}

export default defineConfig({
  // 缓存放项目内：本机系统 temp 目录有权限限制，vitest 写 SSR 缓存会 EPERM 导致测试文件收集不全
  cacheDir: './.vitest-cache',
  plugins: [react(), hoistStylesheet()],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) }
  },
  server: {
    port: 5174,
    proxy: {
      '/api': { target: 'http://localhost:18080', changeOrigin: true },
      '/assets/logo.svg': { target: 'http://localhost:18080', changeOrigin: true }
    }
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts', 'src/**/*.test.tsx']
  },
  build: {
    outDir: '../src/main/resources/static',
    emptyOutDir: true,
    chunkSizeWarningLimit: 1500,
    rollupOptions: {
      output: {
        manualChunks: {
          react: ['react', 'react-dom', 'react-router-dom', 'zustand'],
          antd: ['antd', '@ant-design/icons']
        }
      }
    }
  }
})
