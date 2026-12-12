<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 18px">
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">{{ pageTitle }}</span>
            <span class="muted">{{ unitLabel }} · 每条一周，内容与人员逐行对应</span>
          </div>
          <div class="bar-right">
            <span v-if="weeks.length" class="pick-all">
              <el-checkbox :model-value="allSelected" :disabled="forbidden" @change="toggleSelectAll">全选</el-checkbox>
              <span class="muted">已选 {{ selectedIds.length }} 周</span>
            </span>
            <el-button :loading="loading" @click="reload">刷新</el-button>
            <!-- 导出下拉三选项 -->
            <el-dropdown trigger="click" :disabled="forbidden" @command="onExportCommand">
              <el-button :loading="exporting" :disabled="forbidden" data-testid="export-dropdown">
                导出表格<span class="caret">▾</span>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="selected" data-testid="export-selected">
                    导出选中的表{{ selectedIds.length ? `（已选 ${selectedIds.length} 周）` : '（先勾选要导出的周）' }}
                  </el-dropdown-item>
                  <el-dropdown-item command="all" data-testid="export-all">导出所有表</el-dropdown-item>
                  <el-dropdown-item command="range" data-testid="export-range">按日期范围导出</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <!-- 周工作模板（本单位共用，按星期 × 上下午预置固定工作） -->
            <el-button v-if="!readOnly" :disabled="forbidden" data-testid="open-template" @click="openTemplate">
              模板
            </el-button>
            <el-button v-if="!readOnly" type="primary" :loading="creating" :disabled="forbidden" @click="createWeek">
              + 新建一周
            </el-button>
          </div>
        </div>

        <!-- 权限不足：后端 code:403，绝不白屏 -->
        <el-alert
          v-if="forbidden"
          class="notice"
          type="warning"
          :closable="false"
          show-icon
          title="当前账号暂不能使用周工作安排"
          description="周工作安排的接口没有对当前账号开放（后端返回 403），请联系管理员确认账号角色。"
        />

        <!-- 接口暂时不可用（后端未部署 / 网络异常） -->
        <el-alert
          v-else-if="loadError"
          class="notice"
          type="error"
          :closable="false"
          show-icon
          :title="`周工作安排加载失败：${loadError}`"
        >
          <div class="err-row">
            <span>接口暂不可用时可稍后重试；若刚部署新版本，请确认后端已启动。</span>
            <el-button link type="primary" @click="reload">点击重试</el-button>
          </div>
        </el-alert>

        <!-- 空状态：图示 + 一句提示 -->
        <div v-else-if="!loading && !weeks.length" class="empty-state">
          <svg class="empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
            <rect x="9" y="13" width="46" height="42" rx="4" stroke="currentColor" stroke-width="2" />
            <path d="M9 25h46" stroke="currentColor" stroke-width="2" />
            <path d="M20 8v10M44 8v10" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
            <path d="M19 33h10M19 41h16M19 49h7" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
            <path d="M40 36v10M35 41h10" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
          </svg>
          <div class="empty-text">本周还没有安排，点右上角新建一周</div>
        </div>

        <!-- 每一周：折叠态只有一行标题；展开后四列表格 -->
        <div v-for="w in weeks" :key="w.id" class="week-block" :class="{ open: isOpen(w.id) }">
          <div class="week-head" role="button" tabindex="0" @click="toggle(w)" @keydown.enter.prevent="toggle(w)">
            <!-- 勾选要导出的周 -->
            <el-checkbox
              class="week-pick"
              :model-value="selectedIds.includes(w.id)"
              :disabled="forbidden"
              :data-testid="`pick-week-${w.id}`"
              @click.stop
              @change="(v) => toggleSelect(w.id, v)"
            />
            <span class="chev" :class="{ open: isOpen(w.id) }">▸</span>
            <span class="week-title">{{ titleOf(w) }}</span>
            <span class="week-count">{{ countOf(w) }}</span>
            <span class="head-gap"></span>
            <!-- 把本单位模板套到这一周 -->
            <el-button
              v-if="!readOnly"
              link
              type="primary"
              class="apply-tpl"
              :loading="applyingId === w.id"
              :data-testid="`apply-template-${w.id}`"
              @click.stop="applyTemplate(w)"
            >
              按模板生成
            </el-button>
            <el-button link type="primary" class="exp-week" @click.stop="exportWeek(w)">导出</el-button>
            <el-button v-if="!readOnly" link type="danger" class="del-week" @click.stop="removeWeek(w)">删除本周</el-button>
          </div>

          <div v-if="isOpen(w.id)" class="week-body">
            <div v-if="detailOf(w.id).error" class="detail-error">
              这一周的内容读取失败：{{ detailOf(w.id).error }}
              <el-button link type="primary" @click="loadDetail(w.id, true)">重试</el-button>
            </div>

            <el-table
              v-else
              class="wp-table"
              v-loading="detailOf(w.id).loading"
              :data="detailOf(w.id).rows"
              :span-method="(p) => spanOf(w.id, p)"
              :cell-class-name="(p) => cellClassOf(w.id, p)"
              :row-class-name="rowClassOf"
              row-key="uid"
              border
              size="default"
              empty-text="本周还没有事项，点任意时段的「＋ 添加事项」开始记录"
            >
              <el-table-column label="日期/星期" width="196">
                <template #default="{ row }">
                  <div v-if="row.__add" class="date-cell is-static">
                    <div class="dc-date">{{ monthDay(row.workDate) }}</div>
                    <div class="dc-week">{{ weekdayCn(row.workDate) }}</div>
                  </div>
                  <el-popover v-else trigger="click" :width="190" placement="bottom-start" popper-class="wp-date-pop">
                    <template #reference>
                      <div class="date-cell" :class="{ 'is-saving': row.saving }">
                        <div class="dc-date">{{ monthDay(row.workDate) }}</div>
                        <div class="dc-week">{{ weekdayCn(row.workDate) }}</div>
                      </div>
                    </template>
                    <div class="dp-list">
                      <div
                        v-for="d in daysOf(w)"
                        :key="d"
                        class="dp-item"
                        :class="{ 'is-active': d === row.workDate }"
                        @click="pickDate(w.id, row, d)"
                      >
                        <span class="dp-d">{{ monthDay(d) }}</span>
                        <span class="dp-w">{{ weekdayCn(d) }}</span>
                      </div>
                    </div>
                  </el-popover>
                </template>
              </el-table-column>

              <el-table-column label="时间" width="152">
                <template #default="{ row }">
                  <div class="period-cell">
                    <span class="period-static" :class="row.period === '上午' ? 'is-am' : 'is-pm'">{{ row.period }}</span>
                    <el-button
                      v-if="row.__groupStart && !readOnly"
                      link
                      class="add-in-period"
                      @click="addRowFor(w, row)"
                    >
                      ＋ 添加
                    </el-button>
                  </div>
                </template>
              </el-table-column>

              <el-table-column label="序号" width="86" align="center">
                <template #default="{ row }">
                  <span v-if="row.__seq" class="seq-no">{{ row.__seq }}</span>
                  <span v-else class="seq-no is-empty">—</span>
                </template>
              </el-table-column>

              <el-table-column label="主要内容" min-width="360">
                <template #default="{ row }">
                  <span v-if="row.__ph" class="ph-text">（本时段暂无安排）</span>
                  <el-input
                    v-else
                    v-model="row.content"
                    type="textarea"
                    :autosize="{ minRows: 1 }"
                    placeholder="一行一件事"
                    :disabled="row.saving || readOnly"
                    @change="saveRow(w.id, row)"
                  />
                </template>
              </el-table-column>

              <el-table-column label="人员" width="260">
                <template #default="{ row }">
                  <el-input
                    v-if="!row.__ph"
                    v-model="row.person"
                    placeholder="与左边逐行对应"
                    :disabled="row.saving || readOnly"
                    @change="saveRow(w.id, row)"
                  />
                </template>
              </el-table-column>

              <el-table-column label="操作" width="104" fixed="right">
                <template #default="{ row }">
                  <el-button
                    v-if="!row.__ph && !readOnly"
                    link
                    type="danger"
                    :disabled="row.saving"
                    @click="removeRow(w.id, row)"
                  >
                    删除
                  </el-button>
                </template>
              </el-table-column>
            </el-table>

            <!-- 本周备注。表格最下方整行宽；失焦自动保存，空白提交=清空 -->
            <div v-if="!detailOf(w.id).error" class="week-remark">
              <div class="rm-label">备注</div>
              <el-input
                v-model="detailOf(w.id).remark"
                class="rm-input"
                type="textarea"
                :autosize="{ minRows: 2, maxRows: 6 }"
                :disabled="detailOf(w.id).remarkSaving || readOnly"
                placeholder="本周备注（可留空）：任务要求、临时变化、上级指示…… 改完点空白处即自动保存"
                :data-testid="`week-remark-${w.id}`"
                @blur="saveRemark(w)"
              />
              <div class="rm-foot">
                <span class="rm-msg" :class="detailOf(w.id).remarkMsgType">{{ detailOf(w.id).remarkMsg }}</span>
                <span class="rm-tip">清空内容再点空白处 = 删除备注</span>
              </div>
            </div>

            <div v-if="!detailOf(w.id).error" class="week-foot">
              <span class="hint">
                已按 7 天 × 上午/下午 排好；直接在对应时段点「添加事项」，同一时段要加多条就点「再加一条」。
                内容与人员一行一个事，失焦即自动保存。
              </span>
            </div>
          </div>
        </div>
      </el-card>
    </div>
    <el-dialog v-model="createDialog" title="新建一周" width="440px" append-to-body>
      <div class="dlg-label">选择这一天（任意日期都行）</div>
      <el-date-picker
        v-model="createDate"
        type="date"
        value-format="YYYY-MM-DD"
        placeholder="选择日期"
        style="width: 100%"
      />
      <div class="dlg-hint">
        系统会自动把它归到所在自然周（周一~周日），并生成这 7 天的星期与上午/下午。
        例如选 11月12日，会生成 <b>11月9日-11月15日</b> 那一周。
      </div>
      <template #footer>
        <el-button @click="createDialog = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="doCreateWeek">确定新建</el-button>
      </template>
    </el-dialog>

    <!-- 周工作模板（按星期 × 上午/下午分组，本单位共用一套） -->
    <el-dialog
      v-model="tplDialog"
      title="周工作模板（本单位共用）"
      width="980px"
      append-to-body
      @closed="cancelTplForm"
    >
      <div class="tpl-intro">按星期与上下午保存，套用到某一周时按日期自动对应</div>

      <el-alert
        v-if="tplError"
        class="notice"
        type="error"
        :closable="false"
        show-icon
        :title="`模板加载失败：${tplError}`"
      >
        <div class="err-row">
          <span>接口暂不可用时可稍后重试；若刚部署新版本，请确认后端已启动。</span>
          <el-button link type="primary" @click="loadTemplate">点击重试</el-button>
        </div>
      </el-alert>

      <div v-if="!tplError && !tplLoading && !tplItems.length" class="tpl-empty">
        还没有固定工作，点各时段的＋添加
      </div>

      <table v-if="!tplError" v-loading="tplLoading" class="tpl-table">
        <thead>
          <tr>
            <th class="th-week">星期</th>
            <th v-for="p in PERIODS" :key="p" :class="p === '上午' ? 'th-am' : 'th-pm'">{{ p }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="wd in WEEKDAYS" :key="wd.value">
            <td class="td-week">{{ wd.label }}</td>
            <td v-for="p in PERIODS" :key="p" class="td-slot" :class="{ 'has-form': isTplEditing(wd.value, p) }">
              <div v-for="it in tplItemsOf(wd.value, p)" :key="it.id" class="tpl-item">
                <div class="ti-main">
                  <span class="ti-content">{{ it.content }}</span>
                  <span v-if="it.person" class="ti-person">{{ it.person }}</span>
                </div>
                <span class="ti-ops">
                  <el-button link type="primary" :data-testid="`tpl-edit-${it.id}`" @click="editTplItem(it)">改</el-button>
                  <el-button link type="danger" :data-testid="`tpl-del-${it.id}`" @click="removeTplItem(it)">删</el-button>
                </span>
              </div>

              <div v-if="isTplEditing(wd.value, p)" class="tpl-form">
                <el-input
                  v-model="tplForm.content"
                  size="small"
                  class="tf-content"
                  placeholder="内容，例如：值班电台例行检查"
                  :data-testid="`tpl-input-content-${wd.value}-${p}`"
                />
                <el-input
                  v-model="tplForm.person"
                  size="small"
                  class="tf-person"
                  placeholder="人员（可留空）"
                  :data-testid="`tpl-input-person-${wd.value}-${p}`"
                />
                <div class="tf-ops">
                  <el-button
                    type="primary"
                    size="small"
                    :loading="tplSaving"
                    :data-testid="`tpl-save-${wd.value}-${p}`"
                    @click="saveTplForm"
                  >
                    保存
                  </el-button>
                  <el-button size="small" @click="cancelTplForm">取消</el-button>
                </div>
              </div>
              <el-button
                v-else
                link
                type="primary"
                class="tpl-add"
                :data-testid="`tpl-add-${wd.value}-${p}`"
                @click="startAddTplItem(wd.value, p)"
              >
                ＋ 添加
              </el-button>
            </td>
          </tr>
        </tbody>
      </table>

      <template #footer>
        <el-button @click="tplDialog = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 按日期范围导出（与区间有交集的周都会导出） -->
    <el-dialog v-model="rangeDialog" title="按日期范围导出" width="460px" append-to-body>
      <div class="dlg-label">选择起止日期</div>
      <div class="range-row">
        <el-date-picker
          v-model="rangeFrom"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="开始日期"
          style="width: 100%"
        />
        <span class="range-sep">至</span>
        <el-date-picker
          v-model="rangeTo"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="结束日期"
          style="width: 100%"
        />
      </div>
      <div class="dlg-hint">
        凡与 [开始, 结束] <b>有交集</b>的周都会导出，文件名形如<br />
        <b>周工作安排-2026-11-01至2026-11-30.xlsx</b>
      </div>
      <template #footer>
        <el-button @click="rangeDialog = false">取消</el-button>
        <el-button type="primary" :loading="exporting" @click="doExportRange">导出</el-button>
      </template>
    </el-dialog>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { weekPlanApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { envelopeFromBlob, filenameFromDisposition, saveBlob } from '../utils/download.js'
import { nowClock } from '../utils/time.js'
import {
  addDaysYmd,
  dayKey,
  monthDay,
  monthDayWeekday,
  thisMondayYmd,
  todayYmd,
  weekDays,
  weekTitleWithYear,
  weekdayCn
} from '../utils/weekPlanDate.js'

const PERIODS = ['上午', '下午']
/** 模板的星期维度（1=周一 … 7=周日，与后端 weekday 口径一致） */
const WEEKDAYS = [
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 7, label: '周日' }
]

const auth = useAuthStore()
const weeks = ref([])
const loading = ref(false)
const creating = ref(false)
const forbidden = ref(false)
/** 访客只读 —— 新建/删除/编辑行/备注全部隐藏或禁用（导出属于读操作，保留） */
const readOnly = computed(() => auth.isVisitor)
const loadError = ref('')
const exporting = ref(false)

/** 周工作模板（本单位共用）弹窗状态 */
const tplDialog = ref(false)
const tplLoading = ref(false)
const tplError = ref('')
/** [{ id, weekday, period, content, person, sortNo }] */
const tplItems = ref([])
/** 当前处于编辑态的那一格：{ weekday, period, id, content, person }；null = 没有格子在编辑 */
const tplForm = ref(null)
const tplSaving = ref(false)
/** 正在套模板的周 id（按钮 loading 用） */
const applyingId = ref(null)

/** 展开态缓存：id → { loading, items, error, loaded } */
const details = reactive({})
/** 展开中的周 id */
const openIds = ref([])

let uid = 0

/** 后端 code:403 / HTTP 403 统一友好提示（24.4） */
function is403(e) {
  return !!e && (e.code === 403 || e.status === 403)
}
function errText(e) {
  if (is403(e)) return '当前账号暂不能使用周工作安排'
  return e?.message || '未知错误'
}

/** 页面标题；年份取「今天」所在年，不猜周 */
const pageTitle = computed(() => `${new Date().getFullYear()}年 周工作安排`)
/** 后缀单位名用当前账号所属单位（中心/一部/二部/技术组） */
const unitLabel = computed(() => auth.orgName || auth.roleText || '')

/**
 * 折叠标题：一律以后端返回的 weekTitle 为准，前端不自己拼年份；
 * 后端还没返回该字段时，用带年份的本地兜底（跨年形如 2026年12月29日-2027年1月4日）。
 */
function titleOf(w) {
  if (!w) return ''
  // 后端 summary 同时给 title（= 年份区间 + 「 周工作安排」）与 weekTitle（只有年份区间），
  // 以后端为准；两个都没有时才用本地带年份的兜底（跨年形如 2026年12月29日-2027年1月4日）。
  if (w.title) return w.title
  if (w.weekTitle) return `${w.weekTitle} 周工作安排`
  return weekTitleWithYear(w.weekStart, weekEndOf(w), unitLabel.value)
}

/* ——— 导出三选项（选中 / 全部 / 日期范围） ——— */

/** 勾选要导出的周 id */
const selectedIds = ref([])
const rangeDialog = ref(false)
const rangeFrom = ref('')
const rangeTo = ref('')

const allSelected = computed(() => weeks.value.length > 0 && selectedIds.value.length === weeks.value.length)

function toggleSelect(id, checked) {
  if (checked) {
    if (!selectedIds.value.includes(id)) selectedIds.value = [...selectedIds.value, id]
  } else {
    selectedIds.value = selectedIds.value.filter((x) => x !== id)
  }
}

function toggleSelectAll(checked) {
  selectedIds.value = checked ? weeks.value.map((w) => w.id) : []
}

function onExportCommand(cmd) {
  if (cmd === 'selected') return exportSelected()
  if (cmd === 'all') return exportAllWeeks()
  if (cmd === 'range') {
    // 第一次打开给个「本周一 ~ +30 天」的默认值，之后沿用上次选的区间，用户只改需要的一端
    if (!rangeFrom.value || !rangeTo.value) {
      const monday = thisMondayYmd(todayYmd())
      rangeFrom.value = monday
      rangeTo.value = addDaysYmd(monday, 30)
    }
    rangeDialog.value = true
  }
}

/**
 * 所有导出一律走这段：blob 下载 + Content-Disposition 的 filename*=UTF-8'' 解文件名，
 * 后端把错误包成 blob（JSON 信封）时当场识别并提示，绝不把错误 JSON 存成 .xlsx。
 */
async function runExport(load, fallbackName) {
  if (exporting.value) return null
  exporting.value = true
  try {
    const res = await load()
    const blob = res?.data
    if (!blob || typeof blob.size !== 'number') throw new Error('后端未返回文件内容')
    const envelope = await envelopeFromBlob(blob)
    if (envelope) {
      if (envelope.code === 403) throw Object.assign(new Error('当前账号没有导出周工作安排的权限'), { code: 403 })
      if (envelope.code === 404) throw Object.assign(new Error('后端尚未部署该导出接口'), { code: 404 })
      throw Object.assign(new Error(envelope.message || '导出失败'), { code: envelope.code })
    }
    if (!blob.size) throw new Error('导出文件为空，请稍后重试')
    const headers = res?.headers || {}
    const disposition = headers['content-disposition'] || headers['Content-Disposition'] || ''
    const filename = filenameFromDisposition(disposition, fallbackName)
    saveBlob(blob, filename)
    ElMessage.success(`已开始下载 ${filename}`)
    // 供自动化验收读取：文件名与字节数
    return { filename, size: blob.size, disposition }
  } catch (e) {
    const msg = is403(e) ? '当前账号没有导出周工作安排的权限' : e?.message || '导出失败'
    ElMessage.error(
      e?.status === 404 || e?.code === 404 ? `导出失败：导出接口暂不可用（${msg}）` : `导出失败：${msg}`
    )
    return null
  } finally {
    exporting.value = false
  }
}

/** 「导出选中的表」：POST /api/week-plans/export {ids:[...]} */
async function exportSelected() {
  if (!selectedIds.value.length) {
    ElMessage.warning('先选中要导出的周（在每周左侧勾选，或点上方「全选」）')
    return null
  }
  const ids = [...selectedIds.value]
  return runExport(
    () => weekPlanApi.exportSelected(ids),
    `周工作安排-选中${ids.length}周.xlsx`
  )
}

/** 「导出所有表」：GET /api/week-plans/export-all */
async function exportAllWeeks() {
  return runExport(() => weekPlanApi.exportAll(), '周工作安排-全部.xlsx')
}

/** 「按日期范围导出」：GET /api/week-plans/export-range?from=&to= */
async function doExportRange() {
  const from = String(rangeFrom.value || '').slice(0, 10)
  const to = String(rangeTo.value || '').slice(0, 10)
  if (!from || !to) {
    ElMessage.warning('请把开始日期和结束日期都选上')
    return null
  }
  if (from > to) {
    ElMessage.warning('开始日期不能晚于结束日期')
    return null
  }
  const out = await runExport(
    () => weekPlanApi.exportRange(from, to),
    `周工作安排-${from}至${to}.xlsx`
  )
  if (out) rangeDialog.value = false
  return out
}

/**
 * GET /api/week-plans/{id}/export——单周导出（周标题右侧的「导出」）
 * 走 blob 下载，文件名从 Content-Disposition 的 filename*=UTF-8'' 解；接口没上线时只提示，不白屏。
 */
async function exportWeek(w) {
  if (!w) return null
  return runExport(() => weekPlanApi.export(w.id), `${String(titleOf(w)).replace(/\s+/g, '')}.xlsx`)
}

function detailOf(id) {
  if (!details[id]) {
    details[id] = {
      loading: false,
      items: [],
      rows: [],
      error: '',
      loaded: false,
      // 本周备注（remarkSaved 是服务端已确认的值，用来跳过无意义的 PUT）
      remark: '',
      remarkSaved: '',
      remarkLoaded: false,
      remarkSaving: false,
      remarkMsg: '',
      remarkMsgType: ''
    }
  }
  return details[id]
}

/** weekEnd 一律用后端返回值；后端没给才按 weekStart+6 兜底（前端不参与「算周」） */
function weekEndOf(w) {
  return w.weekEnd || addDaysYmd(w.weekStart, 6)
}
function countOf(w) {
  const d = details[w.id]
  const n = d && d.loaded ? d.items.length : w.itemCount
  return typeof n === 'number' ? `${n} 项` : ''
}
function daysOf(w) {
  return weekDays(w.weekStart)
}
function isOpen(id) {
  return openIds.value.includes(id)
}

function normalizeItems(list) {
  return (Array.isArray(list) ? list : [])
    .map((it) => ({
      uid: ++uid,
      id: it.id ?? null,
      workDate: it.workDate || '',
      period: it.period === '下午' ? '下午' : '上午',
      content: it.content || '',
      person: it.person || '',
      sortNo: it.sortNo ?? 0,
      saving: false
    }))
    .sort((a, b) => {
      const d = dayKey(a.workDate) - dayKey(b.workDate)
      if (d) return d
      if (a.period !== b.period) return a.period === '上午' ? -1 : 1
      return (a.sortNo || 0) - (b.sortNo || 0)
    })
}

async function reload() {
  loading.value = true
  loadError.value = ''
  forbidden.value = false
  try {
    const res = await weekPlanApi.list()
    weeks.value = (Array.isArray(res) ? res : res?.items || []).slice()
  } catch (e) {
    if (is403(e)) forbidden.value = true
    else loadError.value = errText(e)
    weeks.value = []
  } finally {
    loading.value = false
  }
}

async function loadDetail(id, force) {
  const d = detailOf(id)
  if (d.loaded && !force) return
  d.loading = true
  d.error = ''
  try {
    const res = await weekPlanApi.detail(id)
    d.items = normalizeItems(res?.items)
    // 详情里带 remark 就用它；后端还没上线该列时按空串处理（不报错）
    const rm = typeof res?.remark === 'string' ? res.remark : ''
    d.remark = rm
    d.remarkSaved = rm
    d.remarkLoaded = true
    d.remarkMsg = ''
    d.remarkMsgType = ''
    if (res && res.weekStart) {
      const w = weeks.value.find((x) => x.id === id)
      // 详情里的 weekStart/weekEnd 更权威，回填列表项以保证标题准确
      if (w) {
        w.weekStart = res.weekStart
        w.weekEnd = res.weekEnd || w.weekEnd
        // 详情里的 title/weekTitle 同样权威
        if (res.weekTitle) w.weekTitle = res.weekTitle
        if (res.title) w.title = res.title
      }
    }
    d.loaded = true
    rebuildRows(id)
  } catch (e) {
    if (is403(e)) forbidden.value = true
    d.error = errText(e)
    d.items = []
    d.loaded = false
    d.remarkLoaded = false
  } finally {
    d.loading = false
  }
}

async function toggle(w) {
  if (isOpen(w.id)) {
    openIds.value = openIds.value.filter((x) => x !== w.id)
    return
  }
  openIds.value = [...openIds.value, w.id]
  await loadDetail(w.id)
}

const createDialog = ref(false)
const createDate = ref('')

/** 点「＋ 新建一周」：先弹日期选择，不再写死本周 */
function createWeek() {
  createDate.value = todayYmd()
  createDialog.value = true
}

async function doCreateWeek() {
  if (creating.value) return
  creating.value = true
  try {
    const res = await weekPlanApi.create(createDate.value || todayYmd())
    const id = res && (res.id ?? res.planId)
    createDialog.value = false
    ElMessage.success(`已新建 ${titleOf(weeks.value.find((x) => x.id === id) || weeks.value[0] || {})}`)
    await reload()
    const target = id != null ? weeks.value.find((w) => w.id === id) : weeks.value[0]
    if (target && !isOpen(target.id)) {
      openIds.value = [...openIds.value, target.id]
      await loadDetail(target.id, true)
    }
  } catch (e) {
    const msg = errText(e)
    if (/已存在|409/.test(msg)) {
      // 这一周已经建过：自动定位并展开，而不是报错卡住
      const monday = thisMondayYmd(createDate.value || todayYmd())
      await reload()
      const exist = weeks.value.find((w) => w.weekStart === monday)
      createDialog.value = false
      if (exist) {
        if (!isOpen(exist.id)) openIds.value = [...openIds.value, exist.id]
        await loadDetail(exist.id, true)
        ElMessage.info(`这一周已经建好了，已为你展开：${titleOf(exist)}`)
      } else {
        ElMessage.info('这一周已经建好了')
      }
    } else {
      ElMessage.error(is403(e) ? errText(e) : `新建失败：${msg}`)
    }
  } finally {
    creating.value = false
  }
}

async function removeWeek(w) {
  try {
    await ElMessageBox.confirm(
      `确认删除「${titleOf(w)}」？\n删除后这一周的全部安排行一并删除，不可恢复。`,
      '删除本周',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  try {
    await weekPlanApi.remove(w.id)
    weeks.value = weeks.value.filter((x) => x.id !== w.id)
    openIds.value = openIds.value.filter((x) => x !== w.id)
    delete details[w.id]
    ElMessage.success('已删除该周')
  } catch (e) {
    ElMessage.error(`删除失败：${errText(e)}`)
  }
}

/**
 * 「7 天 × 上午/下午」骨架（用户要求：建好一周就自动铺开这 7 天的上下午，
 * 然后手动往每个时段里加行）。
 * 每个时段先列出已有事项，末尾再挂一行「＋ 添加事项 / 再加一条」入口。
 * 这些入口行只用于显示，不落库。
 */
function displayRowsOf(weekId, w) {
  const items = detailOf(weekId).items || []
  const out = []
  for (const d of daysOf(w)) {
    for (const p of PERIODS) {
      const group = items.filter((i) => i.workDate === d && i.period === p)
      if (!group.length) {
        // 空时段：放一行占位，让「＋ 添加」有地方显示
        out.push({
          __ph: true,
          __groupStart: true,
          uid: `ph-${d}-${p}`,
          workDate: d,
          period: p,
          content: '',
          person: ''
        })
      } else {
        group.forEach((i, idx) => {
          i.__seq = idx + 1
          i.__groupStart = idx === 0
          i.__ph = false
          out.push(i)
        })
      }
    }
  }
  return out
}

/** 把骨架行写回缓存。必须是稳定引用：:data 与 span-method 都用同一份，
 *  否则每次渲染新建数组会让 rowIndex 与合并计算错位（曾导致日期显示错行）。 */
function rebuildRows(weekId) {
  const d = detailOf(weekId)
  const w = weeks.value.find((x) => x.id === weekId)
  d.rows = w ? displayRowsOf(weekId, w) : []
}

/** 行底色：上午一班、下午一班，一眼区分；未拿到行号的草稿行额外标红 */
function rowClassOf({ row }) {
  const base = row.period === '上午' ? 'row-am' : 'row-pm'
  return row.draft ? `${base} row-draft` : base
}

/** 给分组边界加粗：日期换了 → grp-first（最重），时段换了 → grp-period（次重） */
function cellClassOf(weekId, { row, rowIndex }) {
  const rows = detailOf(weekId).rows || []
  if (!rows[rowIndex]) return ''
  const prev = rows[rowIndex - 1]
  if (!prev) return 'grp-first'
  if (prev.workDate !== row.workDate) return 'grp-first'
  if (prev.period !== row.period) return 'grp-period'
  return ''
}

/** 在指定时段里新增一条（日期与上下午由所在时段决定） */
async function addRowFor(w, slot) {
  const d = detailOf(w.id)
  if (!d.loaded) await loadDetail(w.id)
  const same = d.items.filter((x) => x.workDate === slot.workDate && x.period === slot.period)
  const draft = {
    uid: ++uid,
    id: null,
    workDate: slot.workDate,
    period: slot.period,
    content: '',
    person: '',
    sortNo: Math.max(0, ...same.map((x) => x.sortNo || 0)) + 1,
    saving: false
  }
  d.items.push(draft)
  // 重排，保证同日期同时段的行相邻，合并单元格才不会断开
  resortItems(d.items)
  rebuildRows(w.id)
}

/**
 * 表格单元格合并（用户要求：相同日期的多项工作，日期只显示一次，后面另起一行）。
 * 第 0 列「日期/星期」按 workDate 合并；第 1 列「时间」按 workDate + period 合并。
 * 返回 {rowspan:0} 表示该格被上面的格子吃掉，不再渲染。
 */
function spanOf(weekId, { row, rowIndex, columnIndex }) {
  if (columnIndex !== 0 && columnIndex !== 1) return { rowspan: 1, colspan: 1 }
  const rows = detailOf(weekId).rows || []
  const sameGroup = (a, b) =>
    columnIndex === 0
      ? a.workDate === b.workDate
      : a.workDate === b.workDate && a.period === b.period

  let first = rowIndex
  while (first > 0 && sameGroup(rows[first - 1], row)) first -= 1
  if (first !== rowIndex) return { rowspan: 0, colspan: 0 }

  let count = 1
  while (first + count < rows.length && sameGroup(rows[first + count], row)) count += 1
  return { rowspan: count, colspan: 1 }
}

/** 打开下拉时记下旧值，用于「改了合并格要把整组一起改」 */
function snapshotGroup(row) {
  row.__grpDate = row.workDate
  row.__grpPeriod = row.period
}

function resortItems(items) {
  items.sort((a, b) => {
    const d = String(a.workDate || '').localeCompare(String(b.workDate || ''))
    if (d !== 0) return d
    const pa = a.period === '上午' ? 0 : 1
    const pb = b.period === '上午' ? 0 : 1
    if (pa !== pb) return pa - pb
    return (a.sortNo || 0) - (b.sortNo || 0)
  })
}

/** 点选日期后用：走整组移动逻辑（同一天的其它事项一起改） */
async function pickDate(weekId, row, d) {
  if (d === row.workDate) return
  snapshotGroup(row)
  row.workDate = d
  await changeGroupDate(weekId, row)
}

/** 改了合并后的「日期」格：整组一起改，否则这组会被拆散 */
async function changeGroupDate(weekId, row) {
  const d = detailOf(weekId)
  const old = row.__grpDate
  row.__grpDate = row.workDate
  if (!old || old === row.workDate) {
    await saveRow(weekId, row)
    return
  }
  const mates = d.items.filter((r) => r !== row && r.workDate === old)
  for (const m of mates) {
    m.workDate = row.workDate
    await saveRow(weekId, m)
  }
  await saveRow(weekId, row)
  resortItems(d.items)
  rebuildRows(weekId)
}

/** 改了合并后的「时间」格：同一日期同一时段的那组一起改 */
async function changeGroupPeriod(weekId, row) {
  const d = detailOf(weekId)
  const old = row.__grpPeriod
  row.__grpPeriod = row.period
  if (!old || old === row.period) {
    await saveRow(weekId, row)
    return
  }
  const mates = d.items.filter((r) => r !== row && r.workDate === row.workDate && r.period === old)
  for (const m of mates) {
    m.period = row.period
    await saveRow(weekId, m)
  }
  await saveRow(weekId, row)
  resortItems(d.items)
  rebuildRows(weekId)
}

/**
 * 内容与人员成对保存：draft 先 POST 换回 id，之后都走 PUT。
 *
 * 【 第 28.1 节 · BUG 根因】POST /week-plans/{id}/items 旧实现返回的是整周详情
 * `detail(planId)`，其 data.id 是【周 id】。若把周 id 当行 id 写进 row.id：
 *   · 该 id 无对应行 → 后续 PUT 404，内容从未入库 → 离开页面就「消失」
 *   · 该 id 恰好命中别的周的行 → 改动写到别人那条 → 「串行」
 * 所以：行 id 只认后端返回的新行 id；拿不到（或明显是整周详情）就报错并保持草稿态，绝不乱写。
 */
async function saveRow(weekId, row) {
  if (!row || row.__ph) return
  const d = detailOf(weekId)
  const body = {
    workDate: row.workDate,
    period: row.period,
    content: row.content || '',
    person: row.person || ''
  }
  row.saving = true
  try {
    if (!row.id) {
      // 没填任何内容就先不落库，留在本地等用户输入
      if (!String(row.content || '').trim() && !String(row.person || '').trim()) return
      const res = await weekPlanApi.addItem(weekId, body)
      // 旧后端会回整周详情 {id:<周id>, weekStart, items:[...]}：这就是 BUG 的来源，必须拒收
      const looksLikeWeekDetail = !!(res && (Array.isArray(res.items) || res.weekStart))
      const newId = typeof res?.id === 'number' ? res.id : Number(res?.id)
      if (looksLikeWeekDetail || !Number.isFinite(newId) || newId <= 0) {
        row.id = null
        row.draft = true
        ElMessage.error(
          '保存失败：未拿到行号（后端未返回新行 id）。内容仍在页面上，请等后端修复后重新编辑该行再保存。'
        )
        return
      }
      row.id = newId
      row.draft = false
      if (res?.sortNo != null) row.sortNo = res.sortNo
      if (res?.workDate) row.workDate = res.workDate
      if (res?.period) row.period = res.period === '下午' ? '下午' : '上午'
      const w = weeks.value.find((x) => x.id === weekId)
      if (w && typeof w.itemCount === 'number') w.itemCount = d.items.length
    } else {
      await weekPlanApi.updateItem(row.id, body)
    }
    row.saveError = ''
    // 保存后重排：保证同日期同时段的行相邻，合并单元格才不会断开
    resortItems(d.items)
    rebuildRows(weekId)
  } catch (e) {
    const notFound = e?.status === 404 || e?.code === 404
    if (notFound && row.id) {
      // 该行 id 在后端不存在（旧 BUG 留下的假行号 / 行已被删）：退回草稿，下次编辑重新 POST，
      // 这样用户看到的内容还有机会真正入库，而不是每次 PUT 都 404、永远静默丢数据。
      row.id = null
      row.draft = true
    }
    row.saveError = errText(e)
    ElMessage.error(
      is403(e)
        ? errText(e)
        : notFound
          ? '保存失败：该行在服务端不存在（404），已转回草稿；请重新编辑这一行再保存一次'
          : `保存失败：${errText(e)}`
    )
  } finally {
    row.saving = false
  }
}

/**
 * 本周备注失焦自动保存（PUT /api/week-plans/{id}/remark）。
 * 三条自律：
 *  1. 详情还没加载（按需加载）时绝不提交——否则会拿一个还没读到值的空串把线上备注清掉；
 *  2. 值与服务端已确认的值相同就不发请求（避免点进点出刷一堆 PUT）；
 *  3. 后端没上线时只给行内提示（404），不清空用户已输入的内容，下次失焦还会重试。
 */
async function saveRemark(w) {
  const d = detailOf(w.id)
  if (!d.remarkLoaded || d.remarkSaving) return
  const next = String(d.remark == null ? '' : d.remark)
  if (next === d.remarkSaved) return
  d.remarkSaving = true
  d.remarkMsg = '保存中…'
  d.remarkMsgType = 'saving'
  try {
    await weekPlanApi.updateRemark(w.id, next)
    d.remarkSaved = next
    d.remarkMsg = next ? `备注已保存 ${nowClock()}` : `备注已清空 ${nowClock()}`
    d.remarkMsgType = 'ok'
  } catch (e) {
    const notFound = e?.status === 404 || e?.code === 404
    d.remarkMsg = is403(e)
      ? '当前账号不能修改备注'
      : notFound
        ? '备注接口未就绪（404），内容暂存在本页，稍后再失焦一次即可重试'
        : `备注保存失败：${errText(e)}`
    d.remarkMsgType = 'err'
  } finally {
    d.remarkSaving = false
  }
}

async function removeRow(weekId, row) {
  const d = detailOf(weekId)
  if (!row.id) {
    d.items = d.items.filter((x) => x.uid !== row.uid)
    rebuildRows(weekId)
    return
  }
  try {
    await weekPlanApi.removeItem(row.id)
    d.items = d.items.filter((x) => x.uid !== row.uid)
    rebuildRows(weekId)
    const w = weeks.value.find((x) => x.id === weekId)
    if (w && typeof w.itemCount === 'number') w.itemCount = d.items.length
    ElMessage.success('已删除该行')
  } catch (e) {
    ElMessage.error(is403(e) ? errText(e) : `删除失败：${errText(e)}`)
  }
}

/* ——— 周工作模板（按星期 × 上下午预置固定工作，本单位共用一套） ——— */

/** 「模板」按钮：打开弹窗并拉一次本单位模板（不存在时后端会自动建空模板） */
function openTemplate() {
  tplDialog.value = true
  cancelTplForm()
  loadTemplate()
}

async function loadTemplate() {
  tplLoading.value = true
  tplError.value = ''
  try {
    const res = await weekPlanApi.templateMine()
    tplItems.value = (Array.isArray(res?.items) ? res.items : []).map((it) => ({
      id: it.id,
      weekday: Number(it.weekday) || 1,
      period: it.period === '下午' ? '下午' : '上午',
      content: it.content || '',
      person: it.person || '',
      sortNo: it.sortNo ?? 0
    }))
  } catch (e) {
    if (is403(e)) forbidden.value = true
    tplError.value = errText(e)
    tplItems.value = []
  } finally {
    tplLoading.value = false
  }
}

/** 某一格（星期 × 时段）已配的条目，按 sortNo 升序 */
function tplItemsOf(weekday, period) {
  return tplItems.value
    .filter((it) => it.weekday === weekday && it.period === period)
    .sort((a, b) => (a.sortNo || 0) - (b.sortNo || 0))
}

function isTplEditing(weekday, period) {
  const f = tplForm.value
  return !!f && f.weekday === weekday && f.period === period
}

function startAddTplItem(weekday, period) {
  tplForm.value = { weekday, period, id: null, content: '', person: '' }
}

function editTplItem(it) {
  tplForm.value = { weekday: it.weekday, period: it.period, id: it.id, content: it.content, person: it.person }
}

function cancelTplForm() {
  tplForm.value = null
}

/** 增 / 改都走这里：成功后重新拉模板，保证弹窗里显示的就是服务端那一份 */
async function saveTplForm() {
  const f = tplForm.value
  if (!f || tplSaving.value) return
  const content = String(f.content || '').trim()
  const person = String(f.person || '').trim()
  if (!content) {
    ElMessage.warning('先把「内容」填上')
    return
  }
  const body = { weekday: f.weekday, period: f.period, content, person }
  tplSaving.value = true
  try {
    if (f.id) await weekPlanApi.templateUpdateItem(f.id, body)
    else await weekPlanApi.templateAddItem(body)
    const wasEdit = !!f.id
    tplForm.value = null
    await loadTemplate()
    ElMessage.success(wasEdit ? '模板已更新' : '已加入模板')
  } catch (e) {
    ElMessage.error(is403(e) ? errText(e) : `模板保存失败：${errText(e)}`)
  } finally {
    tplSaving.value = false
  }
}

async function removeTplItem(it) {
  if (!it || !it.id) return
  try {
    await weekPlanApi.templateRemoveItem(it.id)
    if (tplForm.value && tplForm.value.id === it.id) tplForm.value = null
    await loadTemplate()
    ElMessage.success('已从模板删除')
  } catch (e) {
    ElMessage.error(is403(e) ? errText(e) : `模板删除失败：${errText(e)}`)
  }
}

/**
 * 每周卡片头部的「按模板生成」：POST /api/week-plans/{id}/apply-template
 * 按 weekday 落到该周对应日期；同日同时段 content 相同的由后端跳过（去重）。
 */
async function applyTemplate(w) {
  if (!w || applyingId.value != null) return
  applyingId.value = w.id
  try {
    const res = await weekPlanApi.applyTemplate(w.id)
    const inserted = Number(res?.inserted || 0)
    const skipped = Number(res?.skipped || 0)
    if (!isOpen(w.id)) openIds.value = [...openIds.value, w.id]
    await loadDetail(w.id, true)
    const target = weeks.value.find((x) => x.id === w.id)
    if (target && typeof target.itemCount === 'number') target.itemCount = detailOf(w.id).items.length
    ElMessage.success(`已填入 ${inserted} 条（跳过 ${skipped} 条重复）`)
  } catch (e) {
    ElMessage.error(is403(e) ? errText(e) : `按模板生成失败：${errText(e)}`)
  } finally {
    applyingId.value = null
  }
}

onMounted(reload)

// HQ 与 DEPT 都能用。路由守卫（router/index.js）负责把其它角色弹回 /notices；
// 本页只负责「接口 403 时给中文提示、不白屏」。
</script>

<style scoped>
.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.bar-left {
  display: flex;
  align-items: baseline;
  gap: 14px;
  flex-wrap: wrap;
}

.bar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 全选 + 已选计数、下拉箭头、日期范围弹窗 */
.pick-all {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-right: 4px;
}

.pick-all :deep(.el-checkbox__label) {
  font-size: 18px;
}

.week-pick {
  margin-right: 2px;
}

.caret {
  margin-left: 6px;
  font-size: 15px;
  opacity: 0.75;
}

.range-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.range-sep {
  font-size: 18px;
  color: #5a6b7d;
  flex: 0 0 auto;
}

/* 草稿行（保存时没拿到行号 / 该行在服务端不存在）：红底提醒，内容不丢 */
.wp-table :deep(.row-draft td.el-table__cell) {
  background: #fff2f0 !important;
}

.notice {
  margin: 6px 0 14px;
}

.err-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 42px 12px 34px;
}

.empty-icon {
  width: 64px;
  height: 64px;
  color: #c3cbd8;
}

.empty-text {
  font-size: 21px;
  font-weight: 700;
  color: #1f2329;
}

/* ——— 一周一块 ——— */
.week-block {
  border: 1px solid #e6e9ef;
  border-radius: 10px;
  margin-bottom: 14px;
  overflow: hidden;
  background: #fff;
}

.week-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  cursor: pointer;
  background: #f7f9fc;
  border-bottom: 1px solid transparent;
  user-select: none;
}

.week-head:hover {
  background: #eef4fb;
}

.week-block.open .week-head {
  border-bottom-color: #e6e9ef;
}

.chev {
  font-size: 18px;
  color: #5b6472;
  transition: transform 0.16s ease;
  display: inline-block;
  width: 16px;
  text-align: center;
}

.chev.open {
  transform: rotate(90deg);
}

/* 折叠态那一行标题：永不出现年份 */
.week-title {
  font-size: 21px;
  font-weight: 700;
  color: #1f2329;
  line-height: 1.5;
}

.week-count {
  font-size: 16px;
  color: #5b6472;
  background: #eef1f6;
  border-radius: 999px;
  padding: 1px 10px;
}

.head-gap {
  flex: 1;
}

.del-week {
  font-size: 17px;
}

.week-body {
  padding: 14px 16px 16px;
}

.detail-error {
  font-size: 17px;
  color: #d93026;
  background: #fff1f0;
  border-radius: 8px;
  padding: 12px 14px;
}

.week-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-top: 12px;
}

/* ——— 本周备注（表格下方整行宽，字号跟全站 ≥17px） ——— */
.week-remark {
  margin-top: 14px;
  padding: 12px 14px 10px;
  border: 1px dashed #b9cde2;
  border-radius: 10px;
  background: #fbfdff;
}

.rm-label {
  font-size: 18px;
  font-weight: 700;
  color: #1f4e79;
  margin-bottom: 8px;
}

.rm-input :deep(.el-textarea__inner) {
  font-size: 17px;
  line-height: 1.7;
  min-height: 58px;
}

.rm-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  margin-top: 6px;
  font-size: 16px;
}

.rm-msg {
  min-height: 22px;
  color: #7a8290;
}

.rm-msg.ok {
  color: #2e7d32;
}

.rm-msg.saving {
  color: #1f4e79;
}

.rm-msg.err {
  color: #d93026;
}

.rm-tip {
  color: #8b95a1;
}

.cell-select {
  width: 100%;
}

/* 加深边框分界：日期换天用最重的一条线，上午/下午之间用次重的线 */
.wp-table {
  --el-table-border-color: #b0bfcf;
  font-size: 20px;
}

.wp-table {
  border: 3px solid #10395c;
  border-radius: 10px;
}

/* 竖向边框加粗，与横线一致 */
.wp-table :deep(td.el-table__cell),
.wp-table :deep(th.el-table__cell) {
  border-right: 2px solid #b0bfcf !important;
}

/* 最右侧那条竖线再加粗，收住整个表格 */
.wp-table :deep(.el-table__body tr td:last-child),
.wp-table :deep(.el-table__header tr th:last-child) {
  border-right: 3px solid #10395c !important;
}

/* 输入框高度随内容自适应，不出现内部滚动条 */
.wp-table :deep(.el-textarea__inner) {
  overflow-y: hidden;
  resize: none;
}

.wp-table :deep(td.grp-first) {
  border-top: 3px solid #10395c !important;
}

.wp-table :deep(td.grp-period) {
  border-top: 2px solid #7d93a8 !important;
}

.wp-table :deep(.el-textarea__inner),
.wp-table :deep(.el-input__inner) {
  font-size: 19px;
}

.wp-table :deep(th.el-table__cell) {
  font-size: 19px;
  font-weight: 700;
}

/* 日期列：上行日期、下行星期，两行居中（用户要求） */
.date-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  line-height: 1.35;
  cursor: pointer;
  padding: 6px 4px;
  border-radius: 8px;
  user-select: none;
}

.date-cell:hover {
  background: #eaf3fc;
}

.date-cell.is-saving {
  opacity: 0.6;
  pointer-events: none;
}

/* 时段入口行（不可编辑的骨架行） */
.date-cell.is-static {
  cursor: default;
}

.date-cell.is-static:hover {
  background: transparent;
}

.period-static {
  display: inline-block;
  padding-left: 6px;
  font-size: 20px;
  font-weight: 600;
  color: #1f4e79;
}

.add-in-slot {
  font-size: 19px;
}

.dc-date {
  font-size: 22px;
  font-weight: 700;
}

.dc-week {
  font-size: 19px;
  font-weight: 600;
  color: #46586b;
}

/* 点开后的 7 天选择列表 */
.dp-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.dp-item {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 8px;
  cursor: pointer;
  font-size: 17px;
}

.dp-item:hover {
  background: #eaf3fc;
}

.dp-item.is-active {
  background: #1f4e79;
  color: #fff;
}

.dp-w {
  color: #5a6b7d;
}

.dp-item.is-active .dp-w {
  color: #dbe9f6;
}

/* ═════════ 视觉优化（用户反馈「太丑」）═════════ */

/* 整表：深蓝外框 + 圆角，去掉杂乱的双层边框感 */
.wp-table {
  border: 3px solid #10395c;
  border-radius: 12px;
  overflow: hidden;
  font-size: 20px;
  --el-table-border-color: #c2cfdc;
}

/* 表头：渐变底 + 深蓝字 + 粗下边框 */
.wp-table :deep(th.el-table__cell) {
  background: linear-gradient(#eaf1f8, #dde8f3);
  color: #0f3457;
  font-size: 19px;
  font-weight: 700;
  letter-spacing: 0.5px;
  border-bottom: 2px solid #10395c !important;
  padding: 12px 0;
}

.wp-table :deep(td.el-table__cell) {
  padding: 10px 0;
}

/* 上午 / 下午 两套底色，一眼分块 */
.wp-table :deep(.row-am td.el-table__cell) {
  background: #f7fbff;
}

.wp-table :deep(.row-pm td.el-table__cell) {
  background: #fffcf6;
}

.wp-table :deep(tbody tr:hover td.el-table__cell) {
  background: #e9f3fd !important;
}

/* 序号 */
.seq-no {
  font-size: 20px;
  font-weight: 700;
  color: #1f4e79;
}

.seq-no.is-empty {
  color: #b9c4d0;
  font-weight: 400;
}

/* 时段药丸：上午蓝、下午橙 */
.period-static {
  display: inline-block;
  min-width: 76px;
  text-align: center;
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 19px;
  font-weight: 700;
}

.period-static.is-am {
  background: #e3effb;
  color: #17527f;
}

.period-static.is-pm {
  background: #fcefdc;
  color: #96560f;
}

/* 星期做成小药丸，压在日期下面 */
.dc-week {
  display: inline-block;
  margin-top: 3px;
  padding: 1px 10px;
  border-radius: 999px;
  background: #edf2f8;
  color: #1f4e79;
  font-size: 17px;
  font-weight: 700;
}

/* 正文与人员：加粗加深，别发灰 */
.wp-table :deep(.el-textarea__inner),
.wp-table :deep(.el-input__inner) {
  color: #0d1117;
  font-size: 20px;
  font-weight: 600;
  line-height: 1.6;
}

.wp-table :deep(.el-textarea__inner::placeholder),
.wp-table :deep(.el-input__inner::placeholder) {
  color: #93a1b0;
  font-weight: 400;
}

/* 时段格：药丸 + 添加按钮，上下排 */
.period-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
}

.add-in-period {
  font-size: 18px;
  font-weight: 700;
  color: #1f4e79;
}

.add-in-period:hover {
  color: #0f3457;
  text-decoration: underline;
}

.ph-text {
  display: inline-block;
  padding-left: 8px;
  color: #97a4b3;
  font-size: 18px;
}

/* 新建一周弹窗 */
.dlg-label {
  font-size: 19px;
  font-weight: 600;
  margin-bottom: 10px;
  color: #1f2329;
}

.dlg-hint {
  margin-top: 12px;
  font-size: 17px;
  line-height: 1.6;
  color: #5a6b7d;
}

/* 添加入口做成虚线块，更像"可点的地方" */
.add-in-slot {
  font-size: 19px;
  padding: 7px 16px;
  border: 1px dashed #9db4c9;
  border-radius: 8px;
}

.add-in-slot:hover {
  border-color: #1f4e79;
  background: #eef6ff;
}
/* ═════════ 周工作模板弹窗（7 行星期 × 2 列上午/下午） ═════════ */
.tpl-intro {
  font-size: 17px;
  color: #5a6b7d;
  margin-bottom: 12px;
}

.tpl-empty {
  font-size: 18px;
  color: #8b95a1;
  background: #f7f9fc;
  border: 1px dashed #c2cfdc;
  border-radius: 10px;
  padding: 14px 16px;
  margin-bottom: 12px;
}

.tpl-table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  border: 3px solid #10395c;
  border-radius: 10px;
  overflow: hidden;
}

.tpl-table th,
.tpl-table td {
  border: 1px solid #b0bfcf;
  padding: 8px 10px;
  vertical-align: top;
  font-size: 17px;
}

.tpl-table th {
  background: linear-gradient(#eaf1f8, #dde8f3);
  color: #0f3457;
  font-size: 18px;
  font-weight: 700;
  padding: 10px 0;
  text-align: center;
  border-bottom: 2px solid #10395c;
}

.th-week,
.td-week {
  width: 96px;
  text-align: center;
  font-weight: 700;
  color: #1f4e79;
  background: #f7f9fc;
}

.td-week {
  font-size: 18px;
  vertical-align: middle;
}

.th-am {
  color: #17527f;
}

.th-pm {
  color: #96560f;
}

.td-slot {
  min-height: 42px;
}

.td-slot.has-form {
  background: #f2f8ff;
}

.tpl-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 4px 0;
  border-bottom: 1px dashed #e6e9ef;
}

.tpl-item:last-child {
  border-bottom: none;
}

.ti-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.ti-content {
  font-size: 17px;
  font-weight: 600;
  color: #0d1117;
  word-break: break-all;
}

.ti-person {
  font-size: 16px;
  color: #5a6b7d;
}

.ti-ops {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 4px;
}

.tpl-add {
  font-size: 17px;
  font-weight: 700;
  color: #1f4e79;
}

.tpl-add:hover {
  color: #0f3457;
  text-decoration: underline;
}

.tpl-form {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 6px 0 2px;
}

.tf-content :deep(.el-input__inner),
.tf-person :deep(.el-input__inner) {
  font-size: 17px;
}

.tf-ops {
  display: flex;
  gap: 8px;
}

</style>
