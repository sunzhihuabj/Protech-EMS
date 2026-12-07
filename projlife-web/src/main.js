/**
 * Web 前端入口（S0-14）。
 * Element UI 全量引入（内网部署，无 CDN 依赖；15 册性能口径：按需引入在 S8 优化批次处理）。
 */
import Vue from 'vue'
import ElementUI from 'element-ui'
import '@/styles/element-neutral.scss'
import '@/styles/base.css'
import '@/theme/protech-theme.css'
import '@/theme/protech-components.css'
import '@/styles/protech-element-bridge.css'
// R43 控制台重设计：几何/层级/页面模板层，必须排在桥接层（颜色映射）之后
import '@/styles/protech-console.css'
// R44 图标桥接（生成物）：Element 图标字体 el-icon-* → Lucide 线框，存量模板与组件内部图标不改模板即统一
import '@/styles/protech-icons.css'
import '@/styles/print.css'
import App from '@/App.vue'
import router from '@/router'
import store from '@/store'
import permission from '@/directive/permission'
// 线框图标全局注册（<pt-icon name="search" />）：应用框架与各页模板通用，不走逐页局部注册
import PtIcon from '@/components/pt/PtIcon.vue'
import ProtechTheme from '@/theme'
import { showError } from '@/api/request'

Vue.use(ElementUI, { size: 'small' })
// 全局挂载：组件内 this.$showError（http 统一显式 import @/api/request，不再挂 $http）
Vue.prototype.$showError = showError
Vue.directive('permission', permission)
Vue.component('PtIcon', PtIcon)
Vue.config.productionTip = false

// 首帧主题：本地缓存先行（index.html 已防闪烁，此处对齐运行时状态）

new Vue({
  router,
  store,
  render: h => h(App)
}).$mount('#app')
