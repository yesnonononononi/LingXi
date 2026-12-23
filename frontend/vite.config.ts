import {defineConfig, type ModuleNode, normalizePath, type Plugin} from 'vite'
import vue from '@vitejs/plugin-vue'
import {resolve} from 'node:path'
// dev 代理前缀的唯一真源（含「按路径段锚定」的匹配规则，见文件注释里的 /activity 事故）。
// nodenext 解析下必须写扩展名，`tsconfig.node.json` 已把本文件纳入 include。
import {buildProxyMap} from './vite.proxy-prefixes.ts'
// 开发态默认后端端口（与 `src-tauri/src/backend.rs` 的 DEV_BACKEND_PORT 保持一致）。
const DEV_BACKEND_PORT = 8089

const url = `http://localhost:${DEV_BACKEND_PORT}`

/** dev server 代理表：前缀清单与匹配规则的唯一真源在 `vite.proxy-prefixes.ts`。 */
const proxy = buildProxyMap(url)

/**
 * 在 `server.hmr: false` 模式下同步失效 `@vue/compiler-sfc` 的类型 AST 缓存与脚本缓存。
 *
 * <p>`@vitejs/plugin-vue` 仅在 `handleHotUpdate` 与文件删除时调用 `compiler.invalidateTypeCache`
 * 并通过 `handleTypeDepChange` 清理 `clientCache`，而关闭 HMR 后 Vite 在文件变更时不会触发
 * `handleHotUpdate`；若外部 `.ts` 类型文件新增或修改了 `defineProps<T>()` 引用的类型，
 * 下次手动刷新编译 `.vue` 时就会命中陈旧类型缓存或旧脚本缓存。</p>
 */
function vueNoHmrTypeCachePlugin(targetVuePlugin: Plugin): Plugin {
  return {
    name: 'lingxi:vue-no-hmr-type-cache',
    apply: 'serve',
    configureServer(server) {
      if (server.config.server.hmr !== false) return

      const rawHook = targetVuePlugin.handleHotUpdate
      const handleHotUpdateHook = typeof rawHook === 'function' ? rawHook : rawHook?.handler

      const invalidateAffected = (affected: unknown) => {
        if (!Array.isArray(affected)) return
        for (const mod of affected as ModuleNode[]) {
          if (mod) server.moduleGraph.invalidateModule(mod)
        }
      }

      const invalidateForFile = (rawFile: string) => {
        const file = normalizePath(rawFile)
        if (!file.endsWith('.vue') && handleHotUpdateHook) {
          const result = handleHotUpdateHook.call({} as never, {
            file,
            modules: [],
            timestamp: Date.now(),
            read: async () => '',
            server: {
              moduleGraph: server.moduleGraph,
              ws: {send() {}},
            },
          } as never)
          if (Array.isArray(result)) {
            invalidateAffected(result)
          } else if (result && typeof (result as Promise<unknown>).then === 'function') {
            void (result as Promise<unknown>).then(invalidateAffected)
          }
          return
        }

        const compiler = (
          targetVuePlugin.api as
            | {options?: {compiler?: {invalidateTypeCache?: (filename: string) => void}}}
            | undefined
        )?.options?.compiler
        compiler?.invalidateTypeCache?.(file)
      }

      server.watcher.on('change', invalidateForFile)
      server.watcher.on('add', invalidateForFile)
    },
  }
}

const vuePlugin = vue()

// https://vite.dev/config/
export default defineConfig({
  base: './',
  plugins: [vuePlugin, vueNoHmrTypeCachePlugin(vuePlugin)],
  worker: {
    // 源码高亮 Worker 按需懒加载 shiki 语言分包，必须输出 ES module 格式。
    format: 'es',
  },
  build: {
    rollupOptions: {
      /**
       * 双入口：主应用 + 自绘通知窗口。
       *
       * <p>通知窗口必须是独立页面，不能复用 index.html —— 复用它会把整套 Vue 应用
       * 连同 pinia、路由、API 拦截器一起启动。而通知窗口只需要渲染一张卡片，
       * 且它跑在 `focusable: false` 的置顶小窗里，任何多余初始化都会拖慢首帧。</p>
       *
       * <p><b>生产构建入口只有三页：</b>主应用、通知窗口、插件窗口容器页。插件自己的
       * 页面与资产走 `lx-plugin://` 协议，不参与本构建；`public/` 下不放插件资产，
       * 因此不需要「先打包再由插件裁掉」的产物隔离。</p>
       */
      input: {
        main: resolve(__dirname, 'index.html'),
        notification: resolve(__dirname, 'notification.html'),
        pluginWindow: resolve(__dirname, 'plugin-window.html'),
      },
    },
  },
  server: {
    port: 5174,
    /**
     * 允许读取仓库根：设置页的接入文档直接 `?raw` 引用 `docs/` 下的真源，
     * 默认只放行 `frontend/`，不放行会在 dev 下被拒。
     */
    fs: {
      allow: [resolve(__dirname, '..')],
    },
    // 桌面验证产物与 Tauri Rust 构建产物含独占锁定文件，监听它们会导致开发服务器退出。
    watch: { ignored: ['**/.run/**', '**/src-tauri/**'] },
    proxy,
    /**
     * 关闭热更新：改文件不再自动热替换或整页刷新，必须手动 Ctrl+R 才能看到新代码。
     *
     * <p>Vite 的 full-reload 也走 HMR 通道，所以 {@code hmr: false} 会把两者一起停掉；
     * 生产构建不受影响。</p>
     */
    hmr: false,
  },
})
