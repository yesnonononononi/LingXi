/**
 * 3D 插件内的 i18n 出口：优先走宿主 `globalThis.LingXi.i18n.t()`（随语言切换重算），
 * 宿主运行时未挂载（单测、独立调试）时回退到本文件的中文兜底表。
 */
export type TranslateParams = Record<string, string | number>;

interface HostI18n {
  readonly t: (key: string, params?: TranslateParams) => string;
}

/** 中文兜底文案：键与宿主 `messages.ts` 的 `model3dPlugin` 分组逐条对齐。 */
export const FALLBACK_MESSAGES: Readonly<Record<string, string>> = {
  'model3dPlugin.name': '3D 模型',
  'model3dPlugin.description': '在预览面板中交互查看与轻量编辑 3D 模型（GLB / GLTF / FBX / OBJ / STL）。',
  'model3dPlugin.commandDesc': '在预览面板中打开 3D 模型查看与轻量编辑器',
  'model3dPlugin.defaultTabTitle': '3D 模型',
  'model3dPlugin.newTabCardTitle': '3D 模型',
  'model3dPlugin.newTabCardTooltip': '3D 模型：交互查看与轻量编辑 GLB / GLTF / FBX / OBJ / STL',
  'model3dPlugin.newTabCardDesc': '查看与轻量编辑 GLB / GLTF / FBX / OBJ / STL',

  'model3dPlugin.viewer.open': '打开',
  'model3dPlugin.viewer.openTitle': '打开本地 3D 模型',
  'model3dPlugin.viewer.select': '选择',
  'model3dPlugin.viewer.selectTitle': '选择模式 (Q)',
  'model3dPlugin.viewer.translate': '移动',
  'model3dPlugin.viewer.translateTitle': '移动节点 (W)',
  'model3dPlugin.viewer.rotate': '旋转',
  'model3dPlugin.viewer.rotateTitle': '旋转节点 (E)',
  'model3dPlugin.viewer.scale': '缩放',
  'model3dPlugin.viewer.scaleTitle': '缩放节点 (R)',
  'model3dPlugin.viewer.undo': '撤销',
  'model3dPlugin.viewer.undoTitle': '撤销 (Ctrl+Z)',
  'model3dPlugin.viewer.redo': '重做',
  'model3dPlugin.viewer.redoTitle': '重做 (Ctrl+Y)',
  'model3dPlugin.viewer.wireframe': '线框',
  'model3dPlugin.viewer.wireframeTitle': '切换线框模式',
  'model3dPlugin.viewer.grid': '网格',
  'model3dPlugin.viewer.gridTitle': '显示/隐藏网格',
  'model3dPlugin.viewer.resetView': '复位',
  'model3dPlugin.viewer.resetViewTitle': '重置视角 (F)',
  'model3dPlugin.viewer.inspector': '检查器',
  'model3dPlugin.viewer.inspectorTitle': '节点与材质检查器',
  'model3dPlugin.viewer.askScreenshot': '截图提问',
  'model3dPlugin.viewer.askScreenshotTitle': '截取当前视口并发送到对话框',
  'model3dPlugin.viewer.exportGlb': '导出 GLB',
  'model3dPlugin.viewer.exportGlbTitle': '导出为二进制 GLB 模型',
  'model3dPlugin.viewer.emptyTitle': '拖入 3D 模型或点击打开',
  'model3dPlugin.viewer.emptyDesc': '支持 GLB、GLTF、FBX、OBJ、STL，支持视角观察、节点变换与材质微调',
  'model3dPlugin.viewer.emptyAction': '选择模型文件',
  'model3dPlugin.viewer.parsing': '正在解析 3D 模型…',
  'model3dPlugin.viewer.dropHint': '松开以加载 3D 模型',
  'model3dPlugin.viewer.play': '播放',
  'model3dPlugin.viewer.pause': '暂停',
  'model3dPlugin.viewer.readFailed': '加载 3D 模型失败',
  'model3dPlugin.viewer.readWorkspaceFailed': '读取工作区模型文件失败',
  'model3dPlugin.viewer.workspaceUnsupported': '当前环境不支持直接读取工作区二进制文件，可拖拽或点击「打开」加载本地模型。',
  'model3dPlugin.viewer.unsupportedType': '不支持的文件类型：{name}（支持 {exts}）',
  'model3dPlugin.viewer.exported': '已导出 {name}',
  'model3dPlugin.viewer.exportFailed': '导出 GLB 失败',
  'model3dPlugin.viewer.screenshotSent': '已将当前视口截图发送到对话框',
  'model3dPlugin.viewer.screenshotFailed': '视口截图失败',
  'model3dPlugin.viewer.screenshotPrompt': '请查看这个 3D 模型当前视口截图（{name}）',
  'model3dPlugin.viewer.untitled': '未命名模型',

  'model3dPlugin.inspector.nodes': '场景节点（{count}）',
  'model3dPlugin.inspector.hideNode': '隐藏节点',
  'model3dPlugin.inspector.showNode': '显示节点',
  'model3dPlugin.inspector.visibleShort': '显',
  'model3dPlugin.inspector.hiddenShort': '隐',
  'model3dPlugin.inspector.materialTitle': '材质属性',
  'model3dPlugin.inspector.color': '颜色',
  'model3dPlugin.inspector.metalness': '金属度 {value}',
  'model3dPlugin.inspector.roughness': '粗糙度 {value}',
  'model3dPlugin.inspector.opacity': '不透明度 {value}',
  'model3dPlugin.inspector.materialHint': '点击场景中的网格或左侧节点以编辑材质',

  'model3dPlugin.engine.unsupportedFormat': '暂不支持的模型格式：{ext}',
  'model3dPlugin.engine.noModelToExport': '当前没有可导出的 3D 模型',
  'model3dPlugin.engine.captureFailed': '视口截图生成失败',
  'model3dPlugin.engine.selectedNode': '已选节点',
  'model3dPlugin.engine.animationFallback': '动画 {index}',
};

function interpolate(template: string, params?: TranslateParams): string {
  if (!params) return template;
  return template.replace(/\{(\w+)\}/g, (match: string, name: string) => {
    const value = params[name];
    return value === undefined || value === null ? match : String(value);
  });
}

export function t(key: string, params?: TranslateParams): string {
  const host = (globalThis as unknown as {LingXi?: {i18n?: HostI18n}}).LingXi;
  const fromHost = host?.i18n?.t ? host.i18n.t(key, params) : key;
  if (fromHost !== key) return fromHost;
  return interpolate(FALLBACK_MESSAGES[key] ?? key, params);
}
