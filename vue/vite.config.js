import { fileURLToPath, URL } from 'node:url'
import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  return {
    test: {
      environment: 'jsdom',
      globals: true,
      clearMocks: true,
      setupFiles: ['src/test-setup.js'],
      exclude: ['e2e/**', '**/node_modules/**', '**/dist/**'],
      server: {
        deps: {
          inline: ['element-plus'],
        },
      },
    },
    plugins: [
      vue(),
      tailwindcss(),
    ],
    resolve: {
      alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
    },
    optimizeDeps: {
      include: [
        'vue',
        'vue-router',
        'pinia',
        'axios',
        'element-plus',
        'element-plus/dist/locale/zh-cn.mjs',
        '@element-plus/icons-vue',
        'reka-ui',
        'lucide-vue-next',
        'class-variance-authority',
        'clsx',
        'tailwind-merge',
        '@vueuse/core',
        'echarts/core',
        'echarts/charts',
        'echarts/components',
        'echarts/renderers',
      ],
    },
    css: {
      preprocessorOptions: {
        scss: {
          api: 'modern-compiler',
        },
      },
    },
    build: {
      rollupOptions: {
        output: {
          manualChunks(id) {
            const normalized = id.replace(/\\/g, '/')
            if (!normalized.includes('node_modules')) return
            if (normalized.includes('/echarts/') || normalized.includes('/zrender/')) {
              return 'vendor-charts'
            }
            if (normalized.includes('/element-plus/') || normalized.includes('/@element-plus/')) {
              return 'vendor-element'
            }
            if (normalized.includes('/reka-ui/') || normalized.includes('/lucide-vue-next/')) {
              return 'vendor-ui'
            }
            if (
              normalized.includes('/node_modules/vue/') ||
              normalized.includes('/node_modules/@vue/') ||
              normalized.includes('/node_modules/pinia/') ||
              normalized.includes('/node_modules/vue-router/')
            ) {
              return 'vendor-vue'
            }
          },
        },
      },
    },
    server: {
      port: 5173,
      proxy: {
        '/api/ws': {
          target: env.VITE_API_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
          ws: true,
        },
        '/api': {
          target: env.VITE_API_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
        },
      },
    },
  }
})
