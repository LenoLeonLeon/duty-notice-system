import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/dist/locale/zh-cn.mjs'
import 'element-plus/dist/index.css'
import './styles/global.css'
import 'element-plus/theme-chalk/dark/css-vars.css'
import './styles/dark.css'

import App from './App.vue'
import router from './router/index.js'
import { setUnauthorizedHandler } from './api/http.js'
import { useAuthStore } from './stores/auth.js'
import { initTheme } from './utils/theme.js'

//：应用挂载前先把主题类打上
initTheme()

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 401 → 清 token（拦截器已做）→ 跳登录页
setUnauthorizedHandler(() => {
  if (router.currentRoute.value.path !== '/login') {
    router.replace({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } })
  }
})

app.mount('#app')

// 已有本地 token 时用 /api/auth/me 校准一次角色/单位（账号被改角色或停用后可及时生效）
const auth = useAuthStore()
if (auth.isLoggedIn) {
  auth.fetchMe().catch(() => {})
}
