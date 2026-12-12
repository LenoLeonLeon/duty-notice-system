/**
 * 深浅色主题。
 *
 * 做法：在 <html> 上加/去 `dark` 类，Element Plus 的暗色变量（theme-chalk/dark/css-vars.css）
 * 就会自动接管所有 el-* 组件；项目里自己写的样式由 styles/dark.css 补齐。
 *
 * 选择存在 localStorage，key 固定为 duty_theme（'light' | 'dark'）。
 * index.html 里有一段同 key 的内联脚本，先于应用执行，避免刷新时白屏闪一下。
 */
const KEY = 'duty_theme'

export function getTheme() {
  try {
    const v = localStorage.getItem(KEY)
    return v === 'dark' ? 'dark' : 'light'
  } catch (e) {
    return 'light'
  }
}

export function applyTheme(theme) {
  const t = theme === 'dark' ? 'dark' : 'light'
  const root = document.documentElement
  if (t === 'dark') root.classList.add('dark')
  else root.classList.remove('dark')
  root.setAttribute('data-theme', t)
  // 让浏览器自带的控件（滚动条、表单）也跟着变
  root.style.colorScheme = t
  return t
}

export function setTheme(theme) {
  const t = applyTheme(theme)
  try {
    localStorage.setItem(KEY, t)
  } catch (e) {
    /* 隐私模式写不进去：只是不记忆，不影响使用 */
  }
  return t
}

export function toggleTheme() {
  return setTheme(getTheme() === 'dark' ? 'light' : 'dark')
}

/** 应用启动时调一次（index.html 已经先加过类，这里做一次校正） */
export function initTheme() {
  return applyTheme(getTheme())
}
