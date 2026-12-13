/**
 * 表格列宽记忆—— 一次拖动，之后所有刷新都保持。
 *
 * 做法：全局注册一个 ElTable 包装组件，用它替换 element-plus 的 el-table。
 *  - 拖动表头分隔线时 el-table 会 emit `header-dragend(newWidth, oldWidth, column)`，
 *    这里把新宽度按「页面 + 列」存进 localStorage；
 *  - 组件挂载、以及 data 变化（翻页/刷新/筛选）后，把存下来的宽度写回列定义并 doLayout()。
 *
 * 为什么要包装而不是逐表改：全系统 18 处 el-table，逐个加属性和脚本容易漏、容易写错；
 * 包装一次覆盖所有现有表格和以后新增的表格，页面代码零改动。
 *
 * 存储键：duty_table_widths_v1 → { "<页面路径>::<列签名>": { "<列标识>": 宽度 } }
 * 列签名用列标签拼接，刷新后能对得上，不同表天然区分。
 * 想给某张表固定身份（列会增删时），在 el-table 上加 table-key="xxx" 即可。
 */
import { defineComponent, h, ref, onMounted, nextTick, watch } from 'vue'
import { ElTable } from 'element-plus'

const STORAGE_KEY = 'duty_table_widths_v1'

function readAll() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    const obj = raw ? JSON.parse(raw) : {}
    return obj && typeof obj === 'object' ? obj : {}
  } catch (e) {
    return {}
  }
}

function writeAll(obj) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(obj))
  } catch (e) {
    /* 隐私模式写不进去：只是不记忆，不影响拖动本身 */
  }
}

/** 列的唯一标识：优先 prop（与数据字段绑定），其次 label，最后退化为序号 */
function colKeyOf(col, index) {
  return String(col.property || col.label || 'col' + index)
}

/** 表身份：列标签签名，保证刷新后同一张表算出同一个键 */
function tableKeyOf(basePath, cols) {
  const sig = cols.map((c, i) => colKeyOf(c, i)).join('|')
  return basePath + '::' + sig
}

/** 把保存的宽度写回列定义；返回是否真的改了（需要 doLayout） */
function applyWidths(table, key) {
  if (!table || !key) return false
  const saved = readAll()[key]
  if (!saved) return false
  const cols = table.columns || []
  if (!cols.length) return false
  let changed = false
  cols.forEach((col, i) => {
    const w = saved[colKeyOf(col, i)]
    if (typeof w === 'number' && w > 0 && Math.abs((col.width || 0) - w) > 0.5) {
      col.width = w
      col.realWidth = w
      changed = true
    }
  })
  if (changed && typeof table.doLayout === 'function') table.doLayout()
  return changed
}

const MemTable = defineComponent({
  name: 'ElTable',
  inheritAttrs: false,
  setup(_, { attrs, slots, expose }) {
    // 透传内部 ElTable 的全部方法/属性：页面会调 clearSelection / toggleRowSelection / doLayout 等，
    // 包装后如果只暴露自己，这些调用会变成 “t.clearSelection is not a function”
    const inner = ref(null)

    // 透传内部 ElTable 的全部方法/属性：页面会调 clearSelection / toggleRowSelection / doLayout 等，
    // 包装后若只暴露自己，这些调用会报 “t.clearSelection is not a function”
    expose(
      new Proxy({}, {
        get(_, key) {
          const tb = inner.value
          if (!tb) return undefined
          const v = tb[key]
          return typeof v === 'function' ? v.bind(tb) : v
        },
        set(_, key, value) {
          const tb = inner.value
          if (tb) tb[key] = value
          return true
        },
        has(_, key) {
          return inner.value ? key in inner.value : false
        }
      })
    )
    /** 本次挂载算出来的表身份，拖动时直接用它，避免每次重算 */
    let keyCache = ''
    /** 防止「应用宽度 → 触发布局 → 再次应用」的死循环 */
    let applying = false

    const resolveKey = () => {
      const table = inner.value
      if (!table) return ''
      const cols = table.columns || []
      if (!cols.length) return ''
      if (attrs['table-key']) return 'k:' + attrs['table-key']
      // 用 hash 里的路径（含 query）当页面身份，保证 /notice/1 与 /notice/2 共用一套列宽
      const path = (typeof location !== 'undefined' ? location.hash.replace(/^#/, '') : '').split('?')[0] || '/'
      return tableKeyOf(path, cols)
    }

    const sync = () => {
      if (applying) return
      applying = true
      try {
        const k = resolveKey()
        if (!k) return
        keyCache = k
        applyWidths(inner.value, k)
      } finally {
        applying = false
      }
    }

    // 拖动结束后：先让页面自己的 @header-dragend 照常执行，再记下宽度
    const onHeaderDragend = (newWidth, oldWidth, column, event) => {
      const passthrough = attrs.onHeaderDragend
      if (typeof passthrough === 'function') passthrough(newWidth, oldWidth, column, event)

      const table = inner.value
      if (!table) return
      const key = keyCache || resolveKey()
      if (!key) return
      const cols = table.columns || []
      const idx = cols.indexOf(column)
      const ck = colKeyOf(column, idx < 0 ? cols.length : idx)
      const w = Math.round(Number(newWidth))
      if (!ck || !Number.isFinite(w) || w <= 0) return
      const all = readAll()
      all[key] = all[key] || {}
      all[key][ck] = w
      writeAll(all)
      keyCache = key
    }

    /** 有些页面会用 :width 绑自己的状态，重渲染时会把宽度盖回去，所以补一帧再应用一次 */
    const syncTwice = () => {
      nextTick(() => {
        sync()
        requestAnimationFrame(() => sync())
      })
    }

    onMounted(() => {
      syncTwice()
    })
    // 数据变化（刷新/翻页/筛选）后列会被重算，需重新写回
    watch(
      () => attrs.data,
      () => syncTwice()
    )

    return () =>
      h(
        ElTable,
        {
          ...attrs,
          'table-key': undefined,
          ref: inner,
          onHeaderDragend
        },
        slots
      )
  }
})

/** 在 app 上注册：必须在 app.use(ElementPlus) 之后调用，靠后注册覆盖内置 el-table */
export function registerTableWidthMemory(app) {
  app.component('ElTable', MemTable)
}
