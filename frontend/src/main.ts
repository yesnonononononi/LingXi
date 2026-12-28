import {createApp} from 'vue';
import {createPinia} from 'pinia';
import './style.css';
import App from './App.vue';
import router from './services/router';
import LxInput from './components/common/LxInput.vue';
import LxSelect from './components/common/LxSelect.vue';
import {useBackgroundPreference} from './composables/useBackgroundPreference';
import {assembleExtensions} from './extensions';
import {registerHostComponent} from './plugins/hostComponents';
import {initInstalledPlugins} from './plugins/installedPlugins';
import {bindPluginPrefsStore} from './plugins/pluginHost';
import {useUserConfigStore} from './stores/userConfigStore';
import {loadApiToken} from './utils/apiToken';
import {installTauriMainBridge} from './utils/tauriBridge';
import {syncNativeTheme} from './composables/useTheme';
import {initToolRowMotion} from './composables/useToolRowMotion';

// 若运行在 Tauri 桌面壳内，在任何模块读取 window.desktopAPI 之前先完成兼容桥挂载。
installTauriMainBridge();
syncNativeTheme();
initToolRowMotion();

// 插件可复用的宿主组件必须在加载插件之前登记（`globalThis.LingXi.components` 是启动时的快照）。
registerHostComponent('LxInput', LxInput);
registerHostComponent('LxSelect', LxSelect);

// 启动即完成内置扩展装配、恢复主页背景并加载插件（失败静默回落默认外观，不阻塞首屏启动）。
assembleExtensions();
void useBackgroundPreference().init();
void initInstalledPlugins();
// 预热远程接入凭证：媒体地址（<img src>）只能用查询参数带凭证，必须在首屏渲染前就绪，
// 否则草稿图与排队附件会在第一次绘制时因缺凭证裂图。读失败不影响启动，由 401 文案提示。
void loadApiToken();

const app = createApp(App);
// pinia 先于 router 注册：路由守卫与视图组件都可能在建流前读到 store。
app.use(createPinia());
bindPluginPrefsStore(useUserConfigStore());
app.use(router);
app.mount('#app');
