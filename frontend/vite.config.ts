import {defineConfig} from 'vite'
import vue from '@vitejs/plugin-vue'
import {resolve} from 'node:path'
// dev 代理前缀的唯一真源（含「按路径段锚定」的匹配规则，见文件注释里的 /activity 事故）。
// nodenext 解析下必须写扩展名，`tsconfig.node.json` 已把本文件纳入 include。
import {buildProxyMap} from './vite.proxy-prefixes.ts'

const url = 'http://localhost:8089'

/** dev server 代理表：前缀清单与匹配规则的唯一真源在 `vite.proxy-prefixes.ts`。 */
const proxy = buildProxyMap(url)

// https://vite.dev/config/
export default defineConfig({
  base: './',
  plugins: [vue()],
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
    // Electron 验证产物含独占缓存文件，监听它们会导致开发服务器退出。
    watch: { ignored: ['**/.run/**'] },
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
