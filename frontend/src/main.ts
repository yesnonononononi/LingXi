import {createApp} from 'vue';
import {createPinia} from 'pinia';
import './style.css';
import App from './App.vue';
import router from './services/router';
import {useBackgroundPreference} from './composables/useBackgroundPreference';
import {initInstalledPlugins} from './plugins/installedPlugins';
import {initBuiltinPlugins} from './plugins/builtinPlugins';

// 启动即恢复主页背景并加载插件（失败静默回落默认外观，不阻塞首屏启动）。
void useBackgroundPreference().init();
void initInstalledPlugins();
void initBuiltinPlugins();

const app = createApp(App);
// pinia 先于 router 注册：路由守卫与视图组件都可能在建流前读到 store。
app.use(createPinia());
app.use(router);
app.mount('#app');
