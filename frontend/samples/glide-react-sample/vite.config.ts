import {defineConfig} from 'vite'
import react from '@vitejs/plugin-react'

/**
 * 样板工程的 Vite 配置。
 *
 * <p><b>Glide 源码标记插件只在这个文件里接，且只在 `LINGXI_GLIDE_SAMPLE=1` 时接。</b>
 * 三个理由：</p>
 * <ol>
 *   <li>它会给 dev server 加 `cors: true` 并剥掉 framing 头（上游行为），
 *       放进 LingXi 主前端的 `vite.config.ts` 会污染主应用；</li>
 *   <li>它只在开发期有意义（构建产物里不需要 `data-gl-source`），而 `defineConfig(async)` 的
 *       这个分支只在 `dev` 命令下执行到；</li>
 *   <li>失败必须 **降级不阻断**：插件路径来自运行时的 `node_modules`，没装 Glide 运行时时
 *       import 会失败——那时页面仍要能起、能浏览，只是「可选中但不可写回」。</li>
 * </ol>
 *
 * <p><b>插件从哪来：仓库里钉死的那一份运行时。</b>解析顺序是
 * `frontend/build/glide/node_modules/@srivarsank/glide/dist/vite-plugin.js`（由
 * `npm run glide:runtime` 落盘）→ 兜底裸包名 `@srivarsank/glide/vite-plugin`（本目录自己装了才走得通）。
 * 这样样板工程**不需要再装一份 Glide**：`package.json` / `package-lock.json` 与 glide 无关，
 * 不会出现「锁文件里有、依赖里没有」的漂移，也不会在生产依赖树里多一份 113 包副本。</p>
 */
export default defineConfig(async () => {
  const plugins = [react()]
  const glideEnabled = process.env.LINGXI_GLIDE_SAMPLE === '1'
  if (glideEnabled) {
    /** 钉死运行时里的插件入口（`import.meta.url` 相对解析，不依赖 @types/node）。 */
    const vendored = new URL(
      '../../build/glide/node_modules/@srivarsank/glide/dist/vite-plugin.js',
      import.meta.url
    ).href
    let attached = false
    let lastError: unknown = null
    for (const specifier of [vendored, '@srivarsank/glide/vite-plugin']) {
      try {
        // 动态 import：两种来源都不可用时才降级。拼串 + @vite-ignore 保证不被打包器静态解析。
        const mod = await import(/* @vite-ignore */ `${specifier}`)
        plugins.push(mod.glideSourceStamping())
        console.log(`[sample] 已接入 Glide 源码标记插件（来源: ${specifier}）：元素将带 data-gl-source`)
        attached = true
        break
      } catch (error) {
        lastError = error
      }
    }
    if (!attached) {
      // 打不出标记时只降级为「可浏览、不可写入」，绝不阻断 dev server。
      console.warn('[sample] Glide 源码标记插件不可用，降级为只读演示：', lastError)
    }
  }
  return {
    plugins,
    server: {
      // 端口固定：Glide 的 targetPort 必须与用户填的地址端口一致，随机端口会让代理打空。
      port: 5199,
      strictPort: true,
      // HMR 走**直连 5199**，不能交给页面 location 推导。
      // 页面经 Glide 挂在 /__glide_proxy__/ 下时，iframe 的 location.host 是编辑器端口（7800），
      // 默认逻辑会去连 ws://127.0.0.1:7800，而 Glide 只代理 HTTP 不转发 WebSocket，
      // 于是 @vite/client 反复 "server connection lost. Polling for restart..."，
      // 一旦探活通过就 location.reload() —— 表现为画布白色区域持续闪烁、页面反复重载、选不中元素。
      // 显式 clientPort 让浏览器直连 5199 的 ws，绕开不转发 ws 的代理层。
      hmr: {clientPort: 5199}
    }
  }
})
