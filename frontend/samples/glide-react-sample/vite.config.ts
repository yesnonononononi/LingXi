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
 */
export default defineConfig(async () => {
  const plugins = [react()]
  const glideEnabled = process.env.LINGXI_GLIDE_SAMPLE === '1'
  if (glideEnabled) {
    try {
      // 动态 import：不装 Glide 运行时的时候，这条路径根本不会被解析。
      const {glideSourceStamping} = await import(
        /* webpackIgnore: true */ /* @vite-ignore */ '@srivarsank/glide/vite-plugin'
      )
      plugins.push(glideSourceStamping())
      console.log('[sample] 已接入 Glide 源码标记插件：元素将带 data-gl-source')
    } catch (error) {
      // 打不出标记时只降级为「可浏览、不可写入」，绝不阻断 dev server。
      console.warn('[sample] Glide 源码标记插件不可用，降级为只读演示：', error)
    }
  }
  return {
    plugins,
    server: {
      // 端口固定：Glide 的 targetPort 必须与用户填的地址端口一致，随机端口会让代理打空。
      port: 5199,
      strictPort: true
    }
  }
})
