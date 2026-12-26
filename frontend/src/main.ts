import { createApp } from 'vue';
// global css
import 'virtual:uno.css';
import 'element-plus/theme-chalk/dark/css-vars.css';
import '@/assets/styles/index.scss';

// App、router、store
import App from './App.vue';
import store from './store';
import router from './router';

// 皮肤（U-24 双主题）：样式表按 html[data-skin] 选 4 套令牌之一。
// 必须在 createApp/mount 之前、首帧之前同步执行——晚了会先按默认 T1 渲染再跳所选皮肤（闪变）
import { applyInitialSkin, readStoredPalette, readStoredWorkbenchTheme, syncRoutePalette } from '@/utils/theme';
import { pathWithinBase } from '@/utils/workspaceNav';
applyInitialSkin();

// 自定义指令
import directive from './directive';

// 注册插件
import plugins from './plugins/index'; // plugins

// 高亮组件
// import 'highlight.js/styles/a11y-light.css';
import 'highlight.js/styles/atom-one-dark.css';
import 'highlight.js/lib/common';
import HighLight from '@highlightjs/vue-plugin';

// svg图标
import 'virtual:svg-icons-register';
import ElementIcons from '@/plugins/svgicon';

// permission control
import './permission';

// 国际化
import i18n from '@/lang/index';

// vxeTable
import VXETable from 'vxe-table';
import 'vxe-table/lib/style.css';
VXETable.setConfig({
  zIndex: 999999
});

// 修改 el-dialog 默认点击遮照为不关闭
import { ElDialog } from 'element-plus';
ElDialog.props.closeOnClickModal.default = false;

const app = createApp(App);

// 平台转向 Q4 修订（2026-12-14）：色板只属于智能体工作台，其它页面（旧企业后台、登录页等）一律保持升级前的原样。
// 首帧前按当前地址同步一次——冷启动直达后台页 / 登录页不会先按工作台 ZCode 色板画一帧；
// 2026-12-26 工作台 5 套主题：同一时刻把 data-ws-theme 与 /agent 内的 html.dark 一起落到首帧。
// 之后每次导航由 permission.ts 的 afterEach 发起、App.vue 在新页面进场前落地
syncRoutePalette(pathWithinBase(window.location.pathname, router.options.history.base), readStoredPalette(), readStoredWorkbenchTheme());

app.use(HighLight);
app.use(ElementIcons);
app.use(router);
app.use(store);
app.use(i18n);
app.use(VXETable);
app.use(plugins);
// 自定义指令
directive(app);

app.mount('#app');
