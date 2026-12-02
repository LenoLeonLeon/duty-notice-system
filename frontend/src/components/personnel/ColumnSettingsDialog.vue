<template>
  <el-dialog
    :model-value="visible"
    title="列设置"
    width="640px"
    append-to-body
    @update:model-value="(v) => emit('update:visible', v)"
  >
    <div class="cs-hint">
      勾选即生效，选择按「账号 + 单位」记忆在本机（localStorage），刷新后保持。
      自定义列也能在这里勾选显示 / 隐藏。
    </div>

    <div class="cs-tools">
      <el-button size="small" @click="checkAll">全选</el-button>
      <el-button size="small" @click="uncheckAll">全不选</el-button>
      <span class="cs-count">已显示 {{ shownCount }} / {{ columns.length }} 列</span>
    </div>

    <div class="cs-cols" data-testid="column-settings-list">
      <div v-for="(col, idx) in columns" :key="col.key" class="cs-row" :data-col-key="col.key">
        <el-checkbox
          :model-value="!hidden.includes(col.key)"
          :disabled="locked.includes(col.key)"
          class="cs-item"
          :data-col-key="col.key"
          :title="locked.includes(col.key) ? '必留列，不可隐藏' : ''"
          @update:model-value="(v) => toggle(col.key, v)"
        >
          {{ col.label }}
          <span v-if="locked.includes(col.key)" class="cs-lock">必留</span>
          <span v-else-if="col.isCustom" class="cs-badge">自定义</span>
          <span v-if="isPinned(col)" class="cs-pin">固定最前</span>
        </el-checkbox>
        <!-- §47.3 列排序：调整后界面列顺序与导出列顺序同步变化，按账号记忆 -->
        <span class="cs-order">
          <el-button
            size="small"
            link
            type="primary"
            class="cs-move-up"
            :disabled="!canMoveUp(idx)"
            :title="isPinned(col) ? '序号列固定在最前，不可移动' : '上移一列'"
            data-testid="col-move-up"
            @click="emit('move-column', col.key, -1)"
          >
            上移
          </el-button>
          <el-button
            size="small"
            link
            type="primary"
            class="cs-move-down"
            :disabled="!canMoveDown(idx)"
            :title="isPinned(col) ? '序号列固定在最前，不可移动' : '下移一列'"
            data-testid="col-move-down"
            @click="emit('move-column', col.key, 1)"
          >
            下移
          </el-button>
        </span>
      </div>
    </div>
    <div class="cs-hint">箭头按钮调整列顺序：界面与导出 Excel 一起变，顺序按账号记忆。</div>

    <template v-if="canManage">
      <div class="cs-add">
        <div class="cs-add-title">新增一列</div>
        <div class="cs-add-row">
          <el-input
            v-model="newLabel"
            class="cs-add-input"
            maxlength="20"
            placeholder="列名，如 血型"
            data-testid="new-column-input"
            @keyup.enter="submitAdd"
          />
          <el-button type="primary" :loading="adding" data-testid="new-column-submit" @click="submitAdd">
            新增一列
          </el-button>
        </div>
        <div class="cs-hint">新增的列会出现在表头，中心/管理员可填写值，并随表格一起导出。</div>
      </div>

      <div v-if="customColumns.length" class="cs-custom-list">
        <div v-for="col in customColumns" :key="col.key" class="cs-custom-row">
          <span class="cs-custom-label">{{ col.label }}</span>
          <span class="muted cs-custom-key">{{ col.key }}</span>
          <el-button type="danger" link @click="emit('remove-column', col)">删除该列</el-button>
        </div>
      </div>
    </template>

    <template #footer>
      <span class="cs-foot-hint">列显示设置已自动保存</span>
      <el-button type="primary" @click="emit('update:visible', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

const props = defineProps({
  visible: { type: Boolean, default: false },
  /** 全部列（固定列 + 自定义列），元素形如 {key, label, isCustom} */
  columns: { type: Array, default: () => [] },
  /** 被隐藏的列 key 数组 */
  hidden: { type: Array, default: () => [] },
  /** 是否允许新增 / 删除自定义列（中心 + 管理员） */
  canManage: { type: Boolean, default: false },
  /** 必留列（勾选框 disabled，不可隐藏） */
  lockedKeys: { type: Array, default: () => [] },
  /** 固定在最前的列（序号），不参与排序 */
  pinnedKeys: { type: Array, default: () => ['seq'] },
  adding: { type: Boolean, default: false }
})
const emit = defineEmits([
  'update:visible',
  'update:hidden',
  'toggle',
  'add-column',
  'remove-column',
  'move-column'
])

const newLabel = ref('')

const locked = computed(() => props.lockedKeys || [])
const unlockable = computed(() => props.columns.filter((c) => !locked.value.includes(c.key)))
const customColumns = computed(() => props.columns.filter((c) => c.isCustom))
const shownCount = computed(() => props.columns.length - props.hidden.length)

function isPinned(col) {
  return (props.pinnedKeys || []).includes(col.key)
}

/** 序号列不能动；也不能把别的列挤到序号列前面 */
function canMoveUp(idx) {
  const col = props.columns[idx]
  if (!col || isPinned(col)) return false
  const prev = props.columns[idx - 1]
  return !!prev && !isPinned(prev)
}

function canMoveDown(idx) {
  const col = props.columns[idx]
  if (!col || isPinned(col)) return false
  return idx < props.columns.length - 1
}

/**
 * 只上报「哪一列被改成什么」，由父组件基于自己当前的 hidden 集合计算新集合。
 * 不在弹层里算新数组：连续勾选多列时 props.hidden 还没回流，各自算出来的都是同一份旧值，
 * 只有最后一次会生效（踩过这个坑）。
 */
function toggle(key, checked) {
  emit('toggle', key, checked)
}

function checkAll() {
  emit('update:hidden', [])
}

function uncheckAll() {
  // 必留列不参与「全不选」
  emit('update:hidden', unlockable.value.map((c) => c.key))
}

function submitAdd() {
  const label = newLabel.value.trim()
  if (!label) {
    ElMessage.warning('请先填写列名')
    return
  }
  emit('add-column', label)
  newLabel.value = ''
}

// 关闭弹层时清掉输入框，避免下次打开残留上次没提交完的字
watch(
  () => props.visible,
  (v) => {
    if (!v) newLabel.value = ''
  }
)
</script>

<style scoped>
.cs-hint {
  font-size: 16px;
  color: #7a8290;
  line-height: 1.7;
  margin-bottom: 12px;
}

.cs-tools {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.cs-count {
  font-size: 16px;
  color: #1f4e79;
  background: var(--brand-soft);
  border: 1px solid #c8d8e6;
  border-radius: 999px;
  padding: 1px 12px;
}

.cs-cols {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 12px;
  max-height: 320px;
  overflow: auto;
  padding: 10px 12px;
  border: 1px solid #e7ebf0;
  border-radius: 10px;
  background: #fafbfc;
}

.cs-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
}

.cs-row .cs-item {
  min-width: 0;
  flex: 1 1 auto;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.cs-order {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 2px;
}

.cs-pin {
  margin-left: 6px;
  font-size: 15px;
  color: #1f4e79;
  background: var(--brand-soft);
  border: 1px solid #c8d8e6;
  border-radius: 999px;
  padding: 0 8px;
}

.cs-item {
  margin-right: 0;
  font-size: 18px;
}

.cs-badge {
  margin-left: 6px;
  font-size: 15px;
  color: #1a7f45;
  background: #e7f7ed;
  border: 1px solid #b7e3c7;
  border-radius: 999px;
  padding: 0 8px;
}

.cs-lock {
  margin-left: 6px;
  font-size: 15px;
  color: #8a5a00;
  background: #fff6e0;
  border: 1px solid #f0d9a8;
  border-radius: 999px;
  padding: 0 8px;
}

.cs-add {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed #e0e5eb;
}

.cs-add-title {
  font-size: 18px;
  font-weight: 700;
  margin-bottom: 8px;
}

.cs-add-row {
  display: flex;
  gap: 10px;
  margin-bottom: 6px;
}

.cs-add-input {
  max-width: 300px;
}

.cs-custom-list {
  margin-top: 10px;
  border: 1px solid #e7ebf0;
  border-radius: 10px;
  padding: 6px 12px;
}

.cs-custom-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 4px 0;
  border-bottom: 1px solid #f2f4f7;
}

.cs-custom-row:last-child {
  border-bottom: none;
}

.cs-custom-label {
  font-size: 18px;
  font-weight: 600;
}

.cs-custom-key {
  font-variant-numeric: tabular-nums;
}

.cs-foot-hint {
  float: left;
  font-size: 16px;
  color: #7a8290;
  line-height: 32px;
}
</style>
