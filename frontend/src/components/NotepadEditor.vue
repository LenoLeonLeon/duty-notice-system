<template>
  <div class="np-editor">
    <!-- 工具条：mousedown.prevent 保住选区，否则点按钮时编辑器失焦、格式落不到选中的字上 -->
    <div class="np-tools" data-testid="notepad-tools">
      <button
        type="button"
        class="np-tool"
        title="加粗（Ctrl+B）"
        data-testid="notepad-bold"
        @mousedown.prevent
        @click="cmd('bold')"
      >
        <b>B</b>
      </button>
      <button
        v-for="c in HILITE"
        :key="c.value"
        type="button"
        class="np-tool np-tool-color"
        :title="`${c.label}底色`"
        :data-testid="`notepad-hilite-${c.key}`"
        @mousedown.prevent
        @click="hilite(c.value)"
      >
        <span class="np-swatch" :style="{ background: c.value }"></span>
      </button>
      <button
        type="button"
        class="np-tool"
        title="插入分割线"
        data-testid="notepad-hr"
        @mousedown.prevent
        @click="insertHr"
      >
        ─
      </button>
      <button
        type="button"
        class="np-tool"
        title="清除格式"
        data-testid="notepad-clear"
        @mousedown.prevent
        @click="cmd('removeFormat')"
      >
        ⌫
      </button>
    </div>

    <div
      ref="edRef"
      class="np-body"
      :class="{ empty: isEmpty }"
      contenteditable="true"
      spellcheck="false"
      role="textbox"
      aria-multiline="true"
      :data-placeholder="placeholder"
      data-testid="notepad-editor"
      @input="onInput"
      @paste="onPaste"
      @blur="$emit('blur')"
    ></div>
  </div>
</template>

<script setup>
import { onMounted, ref, watch } from 'vue'

/**
 * 记事本富文本编辑器（加粗 / 底色 / 分割线 / 清除格式）。
 *
 * 存储口径：内部一律用 **HTML** 存（后端 content 字段不裁剪）。
 * 老数据是纯文本，装载时按「没有标签」判定并转成 HTML 显示，用户一编辑就自然升级成 HTML。
 */
const props = defineProps({
  modelValue: { type: String, default: '' },
  placeholder: { type: String, default: '随手记点什么…' }
})
const emit = defineEmits(['update:modelValue', 'blur'])

const HILITE = [
  { key: 'yellow', value: '#ffe066', label: '黄色' },
  { key: 'green', value: '#b2f2bb', label: '绿色' },
  { key: 'blue', value: '#a5d8ff', label: '蓝色' }
]

const edRef = ref(null)
const isEmpty = ref(true)
/** 避免「用户正在打字 → 外部值回流 → 重设 innerHTML」导致光标跳到开头 */
let selfEdit = false

const HTML_HINT = /<(div|br|p|b|strong|i|em|u|span|hr|ul|ol|li)\b[^>]*>/i

function isHtml(s) {
  return HTML_HINT.test(String(s || ''))
}

/** 纯文本 → HTML：转义后换行变 <br>，老记事本内容原样显示 */
function plainToHtml(s) {
  return String(s || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/\n/g, '<br>')
}

/** 只保留编辑器自己能产生的标签与样式，挡掉粘贴/拖拽带进来的脚本类内容 */
function sanitize(html) {
  let h = String(html || '')
  h = h.replace(/<\s*(script|style|iframe|object|embed|link|meta)[^>]*>[\s\S]*?<\s*\/\s*\1\s*>/gi, '')
  h = h.replace(/<\s*(script|style|iframe|object|embed|link|meta)[^>]*\/?>/gi, '')
  h = h.replace(/\son\w+\s*=\s*"[^"]*"/gi, '')
  h = h.replace(/\son\w+\s*=\s*'[^']*'/gi, '')
  h = h.replace(/\son\w+\s*=\s*[^\s>]+/gi, '')
  h = h.replace(/javascript:/gi, '')
  return h
}

function displayHtml() {
  const v = props.modelValue || ''
  return isHtml(v) ? v : plainToHtml(v)
}

function syncFromProps() {
  const el = edRef.value
  if (!el) return
  const next = displayHtml()
  if (el.innerHTML === next) return
  el.innerHTML = next
  isEmpty.value = !next.trim()
}

onMounted(syncFromProps)

watch(
  () => props.modelValue,
  () => {
    if (selfEdit) {
      selfEdit = false
      return
    }
    syncFromProps()
  }
)

function onInput() {
  const el = edRef.value
  if (!el) return
  const html = el.innerHTML
  isEmpty.value = !el.textContent.trim()
  selfEdit = true
  emit('update:modelValue', sanitize(html))
}

/** 粘贴一律转纯文本：避免把外部的字体/颜色/表格一起带进来 */
function onPaste(e) {
  const text = (e.clipboardData || window.clipboardData)?.getData('text/plain') ?? ''
  if (!text) return
  e.preventDefault()
  document.execCommand('insertText', false, text)
}

function focusEditor() {
  if (edRef.value) edRef.value.focus()
}

/** 无选区时先补一个空选区，否则 execCommand 会整个失效 */
function ensureSelection() {
  const el = edRef.value
  if (!el) return
  const sel = window.getSelection()
  if (sel && sel.rangeCount > 0 && el.contains(sel.anchorNode)) return
  el.focus()
  const range = document.createRange()
  range.selectNodeContents(el)
  range.collapse(false)
  sel.removeAllRanges()
  sel.addRange(range)
}

function cmd(name, value) {
  ensureSelection()
  document.execCommand(name, false, value)
  onInput()
}

function hilite(color) {
  ensureSelection()
  // hiliteColor 在部分环境无效，退化为 backColor
  if (!document.execCommand('hiliteColor', false, color)) {
    document.execCommand('backColor', false, color)
  }
  onInput()
}

function insertHr() {
  ensureSelection()
  document.execCommand('insertHorizontalRule')
  // 分割线后补一个空段落，否则光标会卡在线的后面不好继续写
  document.execCommand('insertParagraph')
  onInput()
  focusEditor()
}

defineExpose({ focus: focusEditor })
</script>

<style scoped>
.np-editor {
  display: flex;
  flex-direction: column;
  border: 1px solid #e3e8ee;
  border-radius: 8px;
  background: #fff;
  overflow: hidden;
}

.np-tools {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 5px 6px;
  border-bottom: 1px solid #eef1f5;
  background: #fafbfc;
  flex-wrap: wrap;
}

.np-tool {
  min-width: 30px;
  height: 28px;
  padding: 0 6px;
  border: 1px solid #dde4ec;
  border-radius: 6px;
  background: #fff;
  color: #1f4e79;
  font-family: inherit;
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.np-tool:hover {
  background: #eef4fa;
  border-color: #b9cee2;
}

.np-tool:active {
  background: #e2ecf6;
}

.np-swatch {
  display: block;
  width: 16px;
  height: 16px;
  border-radius: 4px;
  border: 1px solid rgba(0, 0, 0, 0.12);
}

.np-body {
  flex: 1;
  /* 明确文本光标：contenteditable 在部分环境下 cursor:auto 会显示成默认箭头甚至不可见 */
  cursor: text;
  min-height: 220px;
  /* 高度交给外层：悬浮面板里 flex:1 撑满整列，页面里由 .np-editor-host-page 自己限高 */
  max-height: none;
  overflow-y: auto;
  padding: 10px 12px;
  font-size: 17px;
  line-height: 1.75;
  color: #1f2329;
  outline: none;
  word-break: break-word;
}

.np-body:focus {
  border-color: #a3bdd5;
}

/* 空内容时显示占位符 */
.np-body.empty::before {
  content: attr(data-placeholder);
  color: #a8b0bc;
  pointer-events: none;
}

.np-body :deep(hr) {
  border: none;
  border-top: 1px solid #d5dde7;
  margin: 10px 0;
}
</style>
