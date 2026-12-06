import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 表格横向翻列导航。
 *
 * 与旧实现的区别：按钮改为**固定悬浮在视口垂直中央**（position: fixed + top: 50vh），
 * 不再用 position: absolute + top: 50% —— 后者算的是「表格自身高度的一半」，
 * 表格一长按钮就跑到屏幕外，看起来像“不会跟着屏幕走”。
 *
 * 横向位置跟随表格左右边缘实时计算；表格不在视口内时整体隐藏。
 *
 * @param tableRef el-table 的 ref
 * @param columnWidth 可选，返回“一列宽”的函数（缺省 120）
 */
export function useTableScrollNav(tableRef, columnWidth) {
  const canScrollLeft = ref(false)
  const canScrollRight = ref(false)
  /** 表格是否在视口内：不在就隐藏按钮，避免浮在别的页面上 */
  const navVisible = ref(false)
  /** 固定定位的内联样式：左按钮只给 left、右按钮只给 right（同时给会过约束，右侧会被压到左边） */
  const navStyleLeft = ref({})
  const navStyleRight = ref({})

  let scrollerEl = null
  let rootEl = null
  let rafId = 0
  let observer = null
  let retryTimers = []

  function oneColumnWidth() {
    if (typeof columnWidth === 'function') {
      const n = Number(columnWidth())
      if (Number.isFinite(n) && n > 0) return Math.max(80, Math.round(n))
    }
    return 120
  }

  /** Element Plus 的横向滚动容器：优先 el-scrollbar__wrap，退回 body-wrapper */
  function findScroller() {
    if (!rootEl) return null
    const cands = rootEl.querySelectorAll('.el-scrollbar__wrap, .el-table__body-wrapper')
    for (const el of cands) {
      if (el && el.scrollWidth > el.clientWidth + 1) return el
    }
    return cands[0] || null
  }

  function updateScrollState() {
    const el = scrollerEl
    if (!el) {
      canScrollLeft.value = false
      canScrollRight.value = false
      return
    }
    canScrollLeft.value = el.scrollLeft > 1
    canScrollRight.value = el.scrollLeft + el.clientWidth < el.scrollWidth - 1
  }

  function onTableScroll() {
    updateScrollState()
  }

  /** 按表格当前的位置刷新悬浮按钮的位置与可见性 */
  function refreshPosition() {
    rafId = 0
    if (!rootEl || !rootEl.isConnected) return
    const r = rootEl.getBoundingClientRect()
    const vh = window.innerHeight || 0
    const vw = window.innerWidth || 0
    const inView = r.bottom > 8 && r.top < vh - 8
    navVisible.value = inView
    if (!inView) return
    const left = Math.max(4, Math.round(r.left + 8))
    const right = Math.max(4, Math.round(vw - r.right + 8))
    navStyleLeft.value = { top: '50vh', left: left + 'px' }
    navStyleRight.value = { top: '50vh', right: right + 'px' }
  }

  function schedulePosition() {
    if (rafId) return
    rafId = window.requestAnimationFrame(refreshPosition)
  }

  /** 绑定滚动容器（表格重建 / 列变化后需要重绑） */
  async function bindScroller() {
    await nextTick()
    rootEl = tableRef.value?.$el || null
    const el = findScroller()
    if (el && scrollerEl !== el) {
      scrollerEl?.removeEventListener('scroll', onTableScroll)
      scrollerEl = el
      el.addEventListener('scroll', onTableScroll, { passive: true })
    }
    // 可见性交给 IntersectionObserver：首帧布局没算准、切 Tab 重挂载、窗口变化都会触发，
    // 比纯 scroll/resize 可靠（曾出现切 Tab 后要 resize 一下箭头才出来的问题）
    if (rootEl && typeof IntersectionObserver !== 'undefined') {
      observer?.disconnect()
      observer = new IntersectionObserver(() => refreshPosition(), { threshold: 0 })
      observer.observe(rootEl)
    }
    updateScrollState()
    refreshPosition()
  }

  function scrollOneColumn(dir) {
    if (!scrollerEl) bindScroller()
    const el = scrollerEl
    if (!el) return
    const max = el.scrollWidth - el.clientWidth
    const target = Math.max(0, Math.min(max, el.scrollLeft + dir * oneColumnWidth()))
    if (typeof el.scrollTo === 'function') el.scrollTo({ left: target, behavior: 'smooth' })
    else el.scrollLeft = target
    // 平滑滚动要一会儿才停；结束后刷一次两端状态
    window.setTimeout(() => {
      updateScrollState()
      schedulePosition()
    }, 420)
  }

  onMounted(() => {
    window.addEventListener('scroll', schedulePosition, { passive: true })
    window.addEventListener('resize', schedulePosition)
    bindScroller()
    // 数据/列异步渲染完成后表格宽度与位置会变，分几次补算（首帧 getBoundingClientRect 常为 0）
    retryTimers = [150, 400, 900].map((ms) =>
      window.setTimeout(() => {
        bindScroller()
        refreshPosition()
      }, ms)
    )
  })

  onBeforeUnmount(() => {
    window.removeEventListener('scroll', schedulePosition)
    window.removeEventListener('resize', schedulePosition)
    scrollerEl?.removeEventListener('scroll', onTableScroll)
    observer?.disconnect()
    observer = null
    retryTimers.forEach((t) => window.clearTimeout(t))
    retryTimers = []
    if (rafId) window.cancelAnimationFrame(rafId)
    rafId = 0
  })

  return {
    canScrollLeft,
    canScrollRight,
    navVisible,
    navStyleLeft,
    navStyleRight,
    scrollOneColumn,
    bindScroller,
    refreshPosition,
    schedulePosition
  }
}
