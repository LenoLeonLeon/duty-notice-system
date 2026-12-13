<template>
  <div class="tab-body">
    <!-- 在位率统计条（两个 Tab 都有；切换单位同步刷新） -->
    <InPlaceRateBar ref="rateBar" :org-id="orgFilter" />

    <!-- 相位分段控件：现在有变动（默认）/ 未到时间；N 取接口 total -->
    <div class="phase-seg" data-testid="status-phase-seg">
      <button
        v-for="p in PHASES"
        :key="p.value"
        type="button"
        :class="['seg-btn', { on: phase === p.value }]"
        :data-testid="`status-phase-${p.value}`"
        @click="switchPhase(p.value)"
      >
        <span class="seg-text">{{ p.label }}</span>
        <span class="seg-n" :data-testid="`status-phase-${p.value}-count`">{{ phaseTotals[p.value] }}</span>
      </button>
    </div>

    <div class="toolbar">
      <div class="tb-left">
        <el-select
          v-model="categoryFilter"
          class="f-cat"
          placeholder="分类"
          data-testid="status-category-filter"
          @change="onFilterChange"
        >
          <el-option label="全部分类" value="" />
          <el-option v-for="c in statusCategoryOptions" :key="c.value" :label="c.label" :value="c.value" />
        </el-select>
        <el-select
          v-model="typeFilter"
          class="f-type"
          multiple
          collapse-tags
          collapse-tags-tooltip
          placeholder="类型（可多选）"
          data-testid="status-type-filter"
          @change="onFilterChange"
        >
          <el-option v-for="t in statusTypes" :key="t.code" :label="t.label" :value="t.code" />
        </el-select>
        <el-select
          v-model="reviewFilter"
          class="f-review"
          placeholder="审核状态"
          data-testid="status-review-filter"
          @change="onFilterChange"
        >
          <el-option label="全部审核状态" value="" />
          <el-option v-for="o in reviewFilterOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <!-- 归队状态：在队（默认）/ 已归队 / 全部 → 请求带 backed=0|1|all -->
        <el-select
          v-model="backedFilter"
          class="f-backed"
          placeholder="归队状态"
          data-testid="status-backed-filter"
          @change="reload"
        >
          <el-option v-for="o in backedFilterOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-select v-model="orgFilter" class="f-org" placeholder="单位" data-testid="status-org-filter" @change="reload">
          <el-option label="全部单位" value="" />
          <el-option v-for="o in orgs" :key="o.id" :label="o.name" :value="o.id" />
        </el-select>
        <el-date-picker
          v-model="dateRange"
          class="f-range"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="离队起"
          end-placeholder="离队止"
          @change="reload"
        />
        <el-input
          v-model="keyword"
          class="f-keyword"
          placeholder="姓名 / 地点 / 责任人"
          clearable
          data-testid="status-keyword"
          @keyup.enter="reload"
          @clear="reload"
        />
        <el-button :loading="loading" @click="reload">查找</el-button>
      </div>
      <div class="tb-right">
        <!-- 待审核徽章：仅中心/管理员可见，N>0 高亮；点它＝把审核状态筛选设为「待审核」 -->
        <span
          v-if="canReview"
          :class="['pending-badge', pendingCount > 0 ? 'has-pending' : 'no-pending']"
          data-testid="status-pending-badge"
          title="点击只看待审核记录"
          @click="focusPending"
        >待审核 {{ pendingCount }}</span>
        <el-button :loading="loading" data-testid="status-refresh" @click="refreshAll">刷新</el-button>
        <!-- 最近归队（近 30 天）；§45.5 与年度统计并列，均为次要按钮，不挤占主操作 -->
        <el-button data-testid="status-recent-backed" @click="openRecentBacked">最近归队（{{ backedCount }}）</el-button>
        <el-button data-testid="status-yearly" @click="yearlyVisible = true">年度统计</el-button>
        <el-button data-testid="status-column-settings" @click="colSettingsVisible = true">列设置</el-button>
        <el-button :loading="exporting" data-testid="status-export" @click="doExport">导出表格</el-button>
        <el-button v-if="canEdit" data-testid="status-import" @click="openImport">导入更新</el-button>
        <el-button v-if="canEdit" type="primary" data-testid="status-create" @click="openCreate">
          + 新增在位状态
        </el-button>
      </div>
    </div>

    <div class="legend">
      <span class="lg-item"><i class="lg-dot dot-r"></i>今日归队（归队时间＝今天）整行浅红，可点「归队确认」</span>
      <span class="lg-item"><i class="lg-dot dot-y"></i>明日离队（离队时间＝明天）整行浅黄</span>
      <span class="lg-item muted">排序：填写时间倒序（最新填报在最上）</span>
    </div>

    <el-alert
      v-if="fallbackMode"
      class="notice"
      type="warning"
      :closable="false"
      show-icon
      title="在位状态接口暂未提供 新字段，当前为本地兜底数据（仅存本机浏览器）"
      data-testid="status-fallback-banner"
    >
      <div class="err-row">
        <span>原因：{{ loadError || '后端 person-status 接口未就绪' }}。接口就绪后点「重试」即可切回真实数据。</span>
        <el-button link type="primary" @click="retry">重试</el-button>
        <el-button link type="danger" @click="clearLocal">清空本地兜底数据</el-button>
      </div>
    </el-alert>

    <el-alert
      v-if="loadError && !fallbackMode"
      class="notice"
      type="error"
      :closable="false"
      show-icon
      :title="`在位状态加载失败：${loadError}`"
    >
      <div class="err-row">
        <span>接口暂不可用时可稍后重试。</span>
        <el-button link type="primary" @click="reload">点击重试</el-button>
      </div>
    </el-alert>

    <!-- 悬浮左右箭头：与「人员信息」同一套（固定悬浮在视口垂直中央，横向贴表格左右边缘） -->
    <button
      v-show="navVisible"
      type="button"
      class="float-nav float-left"
      :class="{ 'is-off': !canScrollLeft }"
      :style="navStyleLeft"
      :disabled="!canScrollLeft"
      aria-label="向左翻一列"
      title="向左翻一列"
      data-testid="status-scroll-left"
      @click.stop.prevent="scrollOneColumn(-1)"
    >
      ◀
    </button>
    <button
      v-show="navVisible"
      type="button"
      class="float-nav float-right"
      :class="{ 'is-off': !canScrollRight }"
      :style="navStyleRight"
      :disabled="!canScrollRight"
      aria-label="向右翻一列"
      title="向右翻一列"
      data-testid="status-scroll-right"
      @click.stop.prevent="scrollOneColumn(1)"
    >
      ▶
    </button>

    <el-table
      v-if="!loadError || fallbackMode"
      v-loading="loading"
      ref="tableRef"
      class="status-table"
      data-testid="status-table"
      :data="filteredRows"
      :row-class-name="rowClass"
      border
      stripe
      row-key="id"
    >
      <!-- 序号列：固定在最左，按当前排序 1..n 显示，方便口头点名与核对 -->
      <el-table-column
        label="序号"
        width="76"
        align="center"
        class-name="idx-cell"
        label-class-name="idx-cell"
      >
        <template #default="{ $index }">
          <span class="cell-idx" data-testid="cell-index">{{ $index + 1 }}</span>
        </template>
      </el-table-column>

      <el-table-column
        v-for="col in visibleColumns"
        :key="col.key"
        :label="col.label"
        :width="col.width"
        :min-width="col.minWidth"
        :align="col.align || 'left'"
        :class-name="col.pinClass"
        :label-class-name="col.pinClass"
      >
        <template #default="{ row }">
          <span v-if="col.key === 'personName'" class="cell-name" data-testid="cell-name">
            <span class="cn-text">{{ row.personName || '—' }}</span>
            <!-- §44.1/§44.5：颜色只渲染后端 rowColor，文字提示放在姓名单元格小字 -->
            <span
              v-if="colorFlagOf(row)"
              :class="['row-flag', colorFlagOf(row).cls]"
              data-testid="cell-row-flag"
            >{{ colorFlagOf(row).text }}</span>
            <!-- 审核状态小胶囊（带底色）：审核方只看非「已通过」的行，避免整表都是胶囊 -->
            <span
              v-if="showReviewPill(row)"
              :class="['rev-pill', `rev-${reviewOf(row).toLowerCase()}`]"
              data-testid="cell-review-pill"
            >{{ reviewLabelOf(row) }}</span>
            <!--：审核状态列已隐藏，但「已退回」的退回原因仍要在填报单位视角可见（小字） -->
            <span
              v-if="showRejectNote(row)"
              class="rev-note"
              data-testid="cell-review-note"
              :title="reviewNoteOf(row)"
            >退回原因：{{ reviewNoteOf(row) }}</span>
          </span>
          <span v-else-if="col.key === 'position'" class="cell-text">{{ row.position || '—' }}</span>
          <span
            v-else-if="col.key === 'category'"
            :class="['cat-tag', row.category === 'ABSENT' ? 'cat-absent' : row.category === 'IN_PLACE' ? 'cat-in' : 'cat-other']"
            data-testid="cell-category"
          >
            {{ row.categoryLabel || '—' }}
          </span>
          <span v-else-if="col.key === 'typeLabel'" class="type-tag" data-testid="cell-type">
            <!-- 类型前彩色圆点（五色区分） -->
            <i :class="['tp-dot', `tp-${(row.typeCode || '').toLowerCase()}`]" data-testid="cell-type-dot"></i>
            <span class="tp-text">{{ row.typeLabel || '—' }}</span>
            <!--「未到时间」：类型旁灰字「MM-DD 起」代替整行红/黄底色 -->
            <span v-if="startHintOf(row)" class="tp-start" data-testid="cell-type-start">{{ startHintOf(row) }}</span>
          </span>
          <span v-else-if="col.key === 'location'" class="cell-text">{{ row.location || '—' }}</span>
          <span v-else-if="col.key === 'leaveTime'" class="cell-time" data-testid="cell-leave-time">
            <span class="t-date">{{ dayOf(row.leaveTime) || '—' }}</span>
            <span v-if="timeOf(row.leaveTime)" class="t-time">{{ timeOf(row.leaveTime) }}</span>
          </span>
          <span v-else-if="col.key === 'returnTime'" class="cell-time">
            <span class="t-date">{{ dayOf(row.returnTime) || '未定' }}</span>
            <span v-if="timeOf(row.returnTime)" class="t-time">{{ timeOf(row.returnTime) }}</span>
          </span>
          <span v-else-if="col.key === 'phone'" class="cell-num">{{ row.phone || '—' }}</span>
          <span v-else-if="col.key === 'manager'" class="cell-text">{{ row.manager || '—' }}</span>
          <span v-else-if="col.key === 'fillTime'" class="cell-time">
            <span class="t-date">{{ dayOf(row.fillTime) || '—' }}</span>
            <span v-if="timeOf(row.fillTime)" class="t-time">{{ timeOf(row.fillTime) }}</span>
          </span>
          <span v-else-if="col.key === 'remark'" class="cell-text">{{ row.remark || '—' }}</span>
          <span v-else-if="col.key === 'orgName'" class="cell-text">{{ row.orgName || '—' }}</span>
          <div v-else-if="col.key === 'op'" class="op-cell" data-testid="status-ops">
            <template v-if="canOperate(row)">
              <!-- 今日归队（RED）行：醒目的「归队确认」主按钮 -->
              <el-button
                v-if="canConfirmBack(row)"
                type="danger"
                class="btn-back"
                :loading="backingId === row.id"
                data-testid="status-back"
                @click="confirmBack(row)"
              >归队确认</el-button>
              <!-- 已归队记录：已离开在队流程，只保留「撤销归队 / 删除」 -->
              <template v-if="row.backed">
                <el-button type="warning" link :loading="unbackingRowId === row.id" data-testid="status-unback" @click="unbackRow(row)">撤销归队</el-button>
                <el-button type="danger" link data-testid="status-delete" @click="removeRow(row)">删除</el-button>
              </template>
              <template v-else>
                <template v-if="canReview && reviewOf(row) === 'PENDING'">
                  <el-button
                    type="success"
                    link
                    :loading="approvingId === row.id"
                    data-testid="status-approve"
                    @click="approveRow(row)"
                  >通过</el-button>
                  <el-button type="warning" link data-testid="status-reject" @click="openReject(row)">退回</el-button>
                </template>
                <el-button
                  v-if="unitViewer && reviewOf(row) === 'REJECTED'"
                  type="primary"
                  link
                  data-testid="status-resubmit"
                  @click="openEdit(row)"
                >修改重提</el-button>
                <el-button v-else type="primary" link data-testid="status-edit" @click="openEdit(row)">编辑</el-button>
                <el-button type="danger" link data-testid="status-delete" @click="removeRow(row)">删除</el-button>
              </template>
            </template>
            <span v-else class="muted">—</span>
          </div>
        </template>
      </el-table-column>

      <template #empty>
        <div class="empty-state" data-testid="status-empty">
          <svg class="empty-icon" viewBox="0 0 64 64" aria-hidden="true">
            <rect x="8" y="12" width="48" height="40" rx="6" fill="none" stroke="currentColor" stroke-width="3" />
            <path d="M18 26h28M18 36h20" stroke="currentColor" stroke-width="3" stroke-linecap="round" />
          </svg>
          <div class="empty-text">还没有在位状态记录</div>
          <div class="empty-hint">
            {{
              canEdit
                ? '点右上角「+ 新增在位状态」填报本单位人员状态（人员从本单位名册里选）。'
                : '在位状态由两个部门与技术组各自填报，中心与管理员只读查看。'
            }}
          </div>
        </div>
      </template>
    </el-table>

    <!-- ————— 退回 ————— -->
    <el-dialog
      v-model="rejectVisible"
      title="退回到位状态"
      width="560px"
      append-to-body
      class="reject-dialog"
      data-testid="status-reject-dialog"
    >
      <div class="rj-tip">
        退回「<b>{{ rejectTarget?.personName || '该记录' }}</b>」这条在位状态：退回后该单位会看到退回原因，可修改后重提。
      </div>
      <el-input
        v-model="rejectNote"
        type="textarea"
        :rows="3"
        maxlength="255"
        show-word-limit
        placeholder="请填写退回原因（必填）"
        data-testid="status-reject-note"
      />

      <template #footer>
        <el-button @click="rejectVisible = false">取消</el-button>
        <el-button
          type="danger"
          :loading="rejecting"
          data-testid="status-reject-submit"
          @click="submitReject"
        >
          确定退回
        </el-button>
      </template>
    </el-dialog>

    <!-- ————— 列设置 ————— -->
    <ColumnSettingsDialog
      v-model:visible="colSettingsVisible"
      :columns="columnOptions"
      :hidden="hiddenCols"
      :locked-keys="LOCKED_COLS"
      :can-manage="false"
      @update:hidden="onHiddenColsChange"
      @toggle="onToggleCol"
    />

    <!-- ————— 新增 / 编辑：先选人，再填在外信息 ————— -->
    <el-dialog
      v-model="formVisible"
      :title="editingId ? '编辑在位状态' : '新增在位状态'"
      width="760px"
      append-to-body
      class="status-form-dialog"
      data-testid="status-form-dialog"
    >
      <el-alert
        v-if="!persons.length && rosterLoaded"
        class="form-roster-empty"
        type="warning"
        :closable="false"
        show-icon
        data-testid="status-form-roster-empty"
        title="本单位名册还没有人员：请先在『人员信息』里导入或新增人员，再回来填报在位状态。"
      />

      <el-form :model="form" label-width="148px" class="status-form">
        <el-form-item v-if="needUnitPick" label="单位" required>
          <el-select
            v-model="formUnit"
            placeholder="先选单位，再从该单位名册里选人"
            style="width: 100%"
            data-testid="status-form-unit"
            @change="onFormUnitChange"
          >
            <el-option v-for="o in orgs" :key="o.id" :label="o.name" :value="o.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="选择人员" required>
          <el-select
            v-model="form.personId"
            filterable
            clearable
            placeholder="从本单位名册里选人员（可按姓名搜索）"
            style="width: 100%"
            data-testid="status-form-person"
            @change="onPersonChange"
          >
            <el-option
              v-for="p in persons"
              :key="p.id"
              :label="`${p.name}${p.position ? '（' + p.position + '）' : ''}`"
              :value="p.id"
            />
          </el-select>
        </el-form-item>

        <div v-if="selectedPerson" class="person-readonly" data-testid="status-form-person-info">
          <div class="pro-item">
            <span class="pro-label">姓名</span>
            <span class="pro-value" data-testid="person-info-name">{{ selectedPerson.name || '—' }}</span>
          </div>
          <div class="pro-item">
            <span class="pro-label">部职别</span>
            <span class="pro-value" data-testid="person-info-position">{{ selectedPerson.position || '—' }}</span>
          </div>
          <div class="pro-item">
            <span class="pro-label">证件号</span>
            <span class="pro-value mono" data-testid="person-info-idcard">{{ selectedPerson.idCard || '—' }}</span>
          </div>
        </div>
        <div v-else class="form-hint">先选人员：姓名 / 部职别 / 证件号会自动带出，不用手填。</div>

        <el-form-item label="人员在外地点" required>
          <el-input
            v-model="form.location"
            :disabled="step2Disabled"
            placeholder="如 市里 / 卫生队 / 家中"
            data-testid="status-form-location"
          />
        </el-form-item>

        <el-form-item label="在外类型" required>
          <el-radio-group
            v-model="form.typeCode"
            class="type-radios"
            :disabled="step2Disabled"
            data-testid="status-form-type"
            @change="onTypeChange"
          >
            <div v-for="g in statusTypeGroups" :key="g.category" class="type-row">
              <span class="type-row-label">{{ g.label }}</span>
              <el-radio v-for="t in g.types" :key="t.code" :value="t.code" :data-testid="`status-type-${t.code}`">
                {{ t.label }}
              </el-radio>
            </div>
          </el-radio-group>
          <div class="form-hint">
            分类（在位 / 不在位）由类型自动确定，不用再选一次：
            <span
              :class="['cat-tag', form.category === 'ABSENT' ? 'cat-absent' : form.category === 'IN_PLACE' ? 'cat-in' : 'cat-other']"
              data-testid="status-form-category"
            >{{ categoryLabelOf(form.category) || '未选类型' }}</span>
          </div>
        </el-form-item>

        <el-form-item label="具体原因">
          <el-input
            v-model="form.reason"
            :disabled="step2Disabled"
            placeholder="如 家中有事 / 参加集训"
            data-testid="status-form-reason"
          />
        </el-form-item>

        <el-form-item label="离队时间">
          <span class="dp" data-testid="status-form-leave-time">
            <el-date-picker
              v-model="form.leaveTime"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm"
              format="YYYY-MM-DD HH:mm"
              placeholder="选日期时间"
              style="width: 100%"
              :disabled="step2Disabled"
            />
          </span>
        </el-form-item>

        <el-form-item label="归队时间">
          <span class="dp" data-testid="status-form-return-time">
            <el-date-picker
              v-model="form.returnTime"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm"
              format="YYYY-MM-DD HH:mm"
              placeholder="未定可留空"
              style="width: 100%"
              :disabled="step2Disabled"
            />
          </span>
        </el-form-item>

        <el-form-item label="填写时间">
          <span class="dp" data-testid="status-form-fill-time">
            <el-date-picker
              v-model="form.fillTime"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm"
              format="YYYY-MM-DD HH:mm"
              placeholder="默认当前时间"
              style="width: 100%"
              :disabled="step2Disabled"
            />
          </span>
        </el-form-item>

        <el-form-item label="联系电话">
          <el-input
            v-model="form.phone"
            :disabled="step2Disabled"
            placeholder="如 13800138000"
            data-testid="status-form-phone"
          />
        </el-form-item>

        <el-form-item label="管理责任人">
          <el-input
            v-model="form.manager"
            :disabled="step2Disabled"
            placeholder="如 张部门负责人"
            data-testid="status-form-manager"
          />
        </el-form-item>

        <el-form-item label="备注">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            :disabled="step2Disabled"
            placeholder="可空"
            data-testid="status-form-remark"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="saving"
          :disabled="!form.personId || !persons.length"
          data-testid="status-form-save"
          @click="save"
        >
          保存
        </el-button>
      </template>
    </el-dialog>

    <!-- ————— 导入更新（按姓名连接，必须先选具体单位） ————— -->
    <el-dialog v-model="importVisible" title="导入更新在位状态" width="720px" append-to-body class="import-dialog">
      <div class="imp-tip">
        表头按列名匹配、顺序可乱：<b>{{ importHeaders.join(' / ') }}</b>。匹配键＝<b>姓名</b>（本单位名册内唯一匹配）；
        同名已有记录→更新，没有→新增。
      </div>
      <el-alert
        v-if="!orgFilter"
        class="imp-warn"
        type="warning"
        :closable="false"
        show-icon
        data-testid="import-org-required"
        title="请先在顶部选择具体单位（选「全部」时无法导入：不知道往哪个单位的名册里匹配姓名）"
      />
      <div v-else class="imp-org">当前单位：<b>{{ orgNameOf(orgFilter) }}</b></div>

      <el-upload
        class="imp-upload"
        :auto-upload="false"
        :show-file-list="true"
        v-model:file-list="uploadFiles"
        :limit="1"
        accept=".csv,.xlsx"
        :on-change="onFileChange"
        :on-remove="() => (importFile = null)"
        drag
      >
        <div class="imp-upload-text">把 xlsx / csv 拖到这里，或点击选择文件</div>
      </el-upload>

      <div v-if="importResult" class="imp-result" data-testid="import-result">
        <div class="imp-line" data-testid="import-result-line">
          新增 {{ importResult.inserted }} / 更新 {{ importResult.updated }} / 跳过 {{ importResult.skipped }} / 失败
          {{ importResult.errors.length }} 行
        </div>
        <div v-if="importResult.errors.length" class="imp-errors">
          <el-collapse data-testid="import-errors">
            <el-collapse-item :title="`失败 ${importResult.errors.length} 行，点开看原因`" name="err">
              <ul class="imp-err-list">
                <li v-for="(e, i) in importResult.errors" :key="i">第 {{ e.row }} 行：{{ e.reason }}</li>
              </ul>
            </el-collapse-item>
          </el-collapse>
        </div>
        <div v-if="importResult.local" class="imp-src"></div>
      </div>

      <template #footer>
        <el-button @click="importVisible = false">关闭</el-button>
        <el-button
          type="primary"
          :loading="importing"
          :disabled="!importFile || !orgFilter"
          data-testid="status-import-submit"
          @click="submitImport"
        >
          开始导入
        </el-button>
      </template>
    </el-dialog>

    <!-- 最近归队（近 30 天，可撤销） -->
    <RecentBackedDialog v-model="recentBackedVisible" :org-id="orgFilter" @changed="onBackedChanged" />

    <!-- §45.3/§45.4 年度统计（年份 + 汇总 + 三类表 + 导出） -->
    <YearlyStatsDialog
      v-model="yearlyVisible"
      :org-id="orgFilter"
      :org-label="orgFilter ? orgNameOf(orgFilter) : '全部单位'"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { orgApi, personApi, personStatusApi } from '../../api/index.js'
import ColumnSettingsDialog from './ColumnSettingsDialog.vue'
import InPlaceRateBar from './InPlaceRateBar.vue'
import RecentBackedDialog from './RecentBackedDialog.vue'
import YearlyStatsDialog from './YearlyStatsDialog.vue'
import { useAuthStore } from '../../stores/auth.js'
import { envelopeFromBlob, filenameFromDisposition, saveBlob } from '../../utils/download.js'
import { useTableScrollNav } from '../../utils/useTableScrollNav.js'
import {
  STATUS_CATEGORY_OPTIONS,
  STATUS_IMPORT_HEADERS,
  STATUS_TYPE_GROUPS,
  STATUS_TYPES,
  DEPT_OPTIONS,
  buildCsvBlob,
  categoryLabelOf,
  categoryOfType,
  localCreateStatus,
  localDeleteStatus,
  localStore,
  localUpdateStatus,
  lsGet,
  lsSet,
  orgNameOf,
  parseCsvText,
  todayText,
  typeCodeOf,
  typeLabelOf
} from '../../utils/personnel.js'

const auth = useAuthStore()
/**：两个部门 + 技术组各自填写本单位；中心/管理员只读；访客只读 */
//：中心与管理員也可代任意单位录入/导入（分队仍只能本单位）
const canEdit = computed(() => auth.isUnit || auth.isCamp || auth.isAdmin)
/** 中心/管理员需要先选单位再选人 */
const needUnitPick = computed(() => auth.isCamp || auth.isAdmin)

const statusTypeGroups = STATUS_TYPE_GROUPS
const statusTypes = STATUS_TYPES
const statusCategoryOptions = STATUS_CATEGORY_OPTIONS
const importHeaders = STATUS_IMPORT_HEADERS

const orgs = ref(DEPT_OPTIONS.map((o) => ({ id: o.id, name: o.name })))
const orgFilter = ref('')
const categoryFilter = ref('')
const typeFilter = ref([])
const reviewFilter = ref('')
const keyword = ref('')
const dateRange = ref(null)

/* ————— 归队状态筛选（在队＝默认，只发 backed=0） ————— */
const backedFilterOptions = [
  { value: '0', label: '在队' },
  { value: '1', label: '已归队' },
  { value: 'all', label: '全部' }
]
const backedFilter = ref('0')

/* ————— 相位分段：现在有变动（active）/ 未到时间（upcoming） ————— */
const PHASES = [
  { value: 'active', label: '现在有变动' },
  { value: 'upcoming', label: '未到时间' }
]
/** 默认停在「现在有变动」 */
const phase = ref('active')
/** 两档的 N（取接口 total；接口忽略 phase 时取本地分档条数） */
const phaseTotals = ref({ active: 0, upcoming: 0 })
/** 后端两档返回同一批 → 视为忽略 phase，退化为前端本地分档 */
const phaseIgnored = ref(false)
/** 忽略 phase 时缓存的全量行，切换档位不再打接口 */
let ignoredAll = []
/** 两档合并的全量行（回读校验用：新存的行可能落在另一档，不能只看当前档） */
let allPhaseRows = []

/* ————— 列设置 ————— */
const LOCKED_COLS = ['personName']
const COL_DEFS = [
  { key: 'personName', label: '姓名', width: 88 },
  { key: 'position', label: '部职别', width: 88 },
  { key: 'category', label: '分类', width: 92, align: 'center' },
  /* 类型列加了彩色圆点与「MM-DD 起」灰字，列宽跟着放大到 132 */
  { key: 'typeLabel', label: '类型', width: 132, align: 'center' },
  { key: 'location', label: '在外地点', minWidth: 96 },
  { key: 'leaveTime', label: '离队时间', width: 104 },
  { key: 'returnTime', label: '归队时间', width: 104 },
  { key: 'phone', label: '联系电话', width: 116 },
  { key: 'manager', label: '管理责任人', width: 104 },
  { key: 'fillTime', label: '填写时间', width: 104 },
  { key: 'remark', label: '备注', minWidth: 60 },
  { key: 'orgName', label: '填报单位', width: 100, viewerOnly: 'readonly' },
  { key: 'op', label: '操作', width: 190, viewerOnly: 'canEdit' }
]

const colSettingsVisible = ref(false)

function colStoreKey() {
  return `personnel.statusCols.v1.${auth.user?.username || 'anon'}`
}

/** 读本机记忆；必留列即便被旧数据写进隐藏集合也强制可见 */
function loadHiddenCols() {
  const v = lsGet(colStoreKey(), null)
  return Array.isArray(v) ? v.filter((k) => !LOCKED_COLS.includes(k)) : []
}

const hiddenCols = ref(loadHiddenCols())

function persistHiddenCols() {
  lsSet(colStoreKey(), hiddenCols.value)
}

/** 按当前身份决定哪些列存在（填报单位只给只读视角，操作列只给可编辑视角） */
const columnOptions = computed(() =>
  COL_DEFS.filter((c) => {
    if (c.viewerOnly === 'readonly') return !canEdit.value
    if (c.viewerOnly === 'canEdit') return canEdit.value
    return true
  }).map((c) => ({ key: c.key, label: c.label, isCustom: false, locked: LOCKED_COLS.includes(c.key) }))
)

/** 真正渲染的列：先按显隐过滤，再给首列/末列打左右固定桩 */
const visibleColumns = computed(() => {
  const shown = COL_DEFS.filter((c) => {
    if (c.viewerOnly === 'readonly' && canEdit.value) return false
    if (c.viewerOnly === 'canEdit' && !canEdit.value) return false
    return !hiddenCols.value.includes(c.key)
  })
  //：姓名永远占据首列并冻结（sticky left:0），后面的列横向滚动
  const ordered = (() => {
    const arr = [...shown]
    const i = arr.findIndex((c) => c.key === 'personName')
    if (i > 0) {
      const [col] = arr.splice(i, 1)
      arr.unshift(col)
    }
    return arr
  })()
  return ordered.map((c, i) => ({
    ...c,
    // 中心/管理员的操作列有 4 个按钮（通过/退回/编辑/删除），要更宽
    width: c.key === 'op' && !canReview.value ? 148 : c.width,
    pinClass: i === 0 ? 'pin-l1' : i === ordered.length - 1 ? 'pin-r1' : ''
  }))
})

function onHiddenColsChange(next) {
  hiddenCols.value = (Array.isArray(next) ? next : []).filter((k) => !LOCKED_COLS.includes(k))
  persistHiddenCols()
}

function onToggleCol(key, checked) {
  if (LOCKED_COLS.includes(key)) return
  const set = new Set(hiddenCols.value)
  if (checked) set.delete(key)
  else set.add(key)
  hiddenCols.value = [...set]
  persistHiddenCols()
}

/* ————— 审核状态 ————— */
const REVIEW_LABELS = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已退回' }
const reviewFilterOptions = [
  { value: 'PENDING', label: '待审核' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'REJECTED', label: '已退回' }
]

/** 中心 / 管理员＝审核方 */
const canReview = computed(() => auth.isCamp || auth.isAdmin)
/** 填报单位视角＝分队 / 技术组 */
const unitViewer = computed(() => auth.isUnit)

/**
 * 工具栏「待审核 N」徽章的数据源。
 * 口径＝当前已加载且当前账号可见的行里 PENDING 的条数（不叠加其它前端筛选，
 * 否则用别的筛选一过 N 就变 0，反而看不出还有多少待审）。
 */
const pendingCount = computed(() => rawRows.value.filter((r) => reviewOf(r) === 'PENDING').length)

/** 点徽章＝把顶部「审核状态」筛选切到「待审核」 */
function focusPending() {
  reviewFilter.value = 'PENDING'
}

/**
 * 后端 review_* 字段未就绪时的本机审核痕迹（仅浏览器，随记录 id 记）。
 * 后端一旦返回 reviewStatus 就以它为准，本机痕迹只作缺失时的兜底显示。
 */
const REVIEW_STORE_KEY = 'personnel.review.v1'
const reviewOverrides = ref(lsGet(REVIEW_STORE_KEY, {}) || {})

function saveReviewOverrides() {
  lsSet(REVIEW_STORE_KEY, reviewOverrides.value)
}

function setReviewOverride(id, status, note) {
  const key = String(id)
  const m = { ...reviewOverrides.value }
  if (!status) delete m[key]
  else m[key] = { status, note: note || '' }
  reviewOverrides.value = m
  saveReviewOverrides()
}

function normReview(v) {
  const s = String(v || '').toUpperCase()
  return REVIEW_LABELS[s] ? s : ''
}

/** 审核状态：后端字段 > 本机兜底 > 默认 PENDING（分队/技术组提交的初始态） */
function reviewOf(row) {
  const own = normReview(row.reviewStatus)
  if (own) return own
  const local = reviewOverrides.value[String(row.id)]
  return normReview(local?.status) || 'PENDING'
}

function reviewNoteOf(row) {
  if (row.reviewNote) return row.reviewNote
  const local = reviewOverrides.value[String(row.id)]
  return local?.note || ''
}

function reviewLabelOf(row) {
  return REVIEW_LABELS[reviewOf(row)] || '待审核'
}

/**：已退回的行在填报单位视角下额外显示退回原因（小字） */
function showRejectNote(row) {
  return unitViewer.value && reviewOf(row) === 'REJECTED' && !!reviewNoteOf(row)
}

/** 操作列是否给按钮：分队只能动本单位的行，中心/管理员可动任意行 */
function canOperate(row) {
  return canReview.value || isMine(row)
}

/* ————— 通过 / 退回 ————— */
const approvingId = ref(null)
const rejecting = ref(false)
const rejectVisible = ref(false)
const rejectTarget = ref(null)
const rejectNote = ref('')

/**
 * 审核接口「还没上线」的判定：只有 HTTP 层的 404/405/5xx 才算未就绪（路由没挂上）；
 * HTTP 200 + 业务 code（如 403 无权、404 记录不存在）是后端的真实答复，必须原样报给用户。
 */
function reviewApiMissing(e) {
  const status = e?.status
  if (status === undefined || status === null) return false
  return [404, 405, 501, 502, 503, 504].includes(status)
}

async function approveRow(row) {
  approvingId.value = row.id
  try {
    let viaApi = false
    try {
      await personStatusApi.approve(row.id)
      viaApi = true
    } catch (e) {
      if (!reviewApiMissing(e)) throw e
    }
    setReviewOverride(row.id, 'APPROVED', '')
    await reload()
    ElMessage.success(viaApi ? '已通过' : '已通过（后端审核接口未就绪，本次仅记在本机）')
  } catch (e) {
    ElMessage.error(`通过失败：${e?.message || '未知错误'}`)
  } finally {
    approvingId.value = null
  }
}

function openReject(row) {
  rejectTarget.value = row
  rejectNote.value = ''
  rejectVisible.value = true
}

async function submitReject() {
  const note = String(rejectNote.value || '').trim()
  if (!note) {
    // 契约：退回原因必填非空
    ElMessage.warning('请填写退回原因')
    return
  }
  const row = rejectTarget.value
  rejecting.value = true
  try {
    let viaApi = false
    try {
      await personStatusApi.reject(row.id, note)
      viaApi = true
    } catch (e) {
      if (!reviewApiMissing(e)) throw e
    }
    setReviewOverride(row.id, 'REJECTED', note)
    rejectVisible.value = false
    await reload()
    ElMessage.success(viaApi ? '已退回' : '已退回（后端审核接口未就绪，本次仅记在本机）')
  } catch (e) {
    ElMessage.error(`退回失败：${e?.message || '未知错误'}`)
  } finally {
    rejecting.value = false
  }
}

/* ————— 归队确认 / 撤销归队 ————— */
const rateBar = ref(null)
const backingId = ref(null)
const unbackingRowId = ref(null)
const recentBackedVisible = ref(false)
const yearlyVisible = ref(false)
/** 工具栏「最近归队（N）」的 N＝近 30 天归队条数 */
const backedCount = ref(0)

/**
 * 行内文字标识：只读后端 rowColor，前端不按时间自己算颜色。
 * RED＝今日归队、YELLOW＝明日离队。
 */
function colorFlagOf(row) {
  if (row?.rowColor === 'RED') return { text: '今日归队', cls: 'flag-red' }
  if (row?.rowColor === 'YELLOW') return { text: '明日离队', cls: 'flag-yellow' }
  return null
}

/** 只有「今日归队且尚未归队确认」的行才给「归队确认」按钮 */
function canConfirmBack(row) {
  return !!row && row.rowColor === 'RED' && !row.backed && canOperate(row)
}

async function refreshRate() {
  try {
    await rateBar.value?.load()
  } catch (e) {
    /* 统计条自身有降级提示，这里不打断主流程 */
  }
}

/** 「刷新」＝列表 + 在位率统计条一起刷（归队/撤销后数字才不会看着没变） */
async function refreshAll() {
  await reload()
  await refreshRate()
}

async function loadBackedCount() {
  try {
    const res = await personStatusApi.backed({
      days: 30,
      orgId: orgFilter.value === '' ? undefined : orgFilter.value
    })
    backedCount.value = Array.isArray(res?.items) ? res.items.length : Number(res?.total) || 0
  } catch (e) {
    backedCount.value = 0
  }
}

function openRecentBacked() {
  recentBackedVisible.value = true
}

/** 撤销归队后：主列表会多回一条记录（默认在队筛选），统计条同步回落 */
async function onBackedChanged() {
  await reload()
  await refreshRate()
}

async function confirmBack(row) {
  const name = row.personName || '该人员'
  try {
    await ElMessageBox.confirm(
      `确认 ${name} 今日归队？确认后该记录将从在位状态列表移除，可在「最近归队」里撤销。`,
      '归队确认',
      { type: 'warning', confirmButtonText: '确认归队', cancelButtonText: '取消' }
    )
  } catch (e) {
    return
  }
  backingId.value = row.id
  try {
    let viaApi = false
    try {
      await personStatusApi.back(row.id)
      viaApi = true
    } catch (e) {
      // 后端未就绪（404/5xx）时退化为「本机隐藏这一行」，不让用户被卡住
      if (!isNotReady(e)) throw e
    }
    if (!viaApi) {
      rawRows.value = rawRows.value.filter((r) => String(r.id) !== String(row.id))
      ElMessage.success('已确认归队（后端归队接口未就绪，本次仅在本机列表隐藏）')
      return
    }
    await reload()
    await loadBackedCount()
    await refreshRate()
    ElMessage.success('已确认归队')
  } catch (e) {
    ElMessage.error(`归队确认失败：${e?.message || '未知错误'}`)
  } finally {
    backingId.value = null
  }
}

/** 已归队记录在「已归队 / 全部」筛选下也能直接撤销 */
async function unbackRow(row) {
  try {
    await ElMessageBox.confirm(
      `撤销「${row.personName || '该人员'}」的归队确认？撤销后该记录重新回到在队列表。`,
      '撤销归队',
      { type: 'warning', confirmButtonText: '撤销归队', cancelButtonText: '取消' }
    )
  } catch (e) {
    return
  }
  unbackingRowId.value = row.id
  try {
    await personStatusApi.unback(row.id)
    await reload()
    await loadBackedCount()
    await refreshRate()
    ElMessage.success('已撤销归队')
  } catch (e) {
    ElMessage.error(`撤销失败：${e?.message || '未知错误'}`)
  } finally {
    unbackingRowId.value = null
  }
}

const rawRows = ref([])
const loading = ref(false)
const loadError = ref('')
/** 接口未就绪（或旧结构丢弃新字段）时切到本地兜底数据 */
const fallbackMode = ref(false)

function isNotReady(e) {
  const s = e?.status ?? (typeof e?.code === 'number' ? e.code : null)
  if (!s) return true
  return [404, 500, 501, 502, 503, 504].includes(s)
}

function dayOf(v) {
  return String(v || '').slice(0, 10)
}

function timeOf(v) {
  const s = String(v || '')
  return s.length >= 16 ? s.slice(11, 16) : ''
}

/* ————— 相位（现在有变动 / 未到时间） ————— */

/** 「未到时间」口径（与后端一致）：未归队确认 且 离队时间 > 今天 */
function isUpcomingRow(r) {
  const d = dayOf(r.leaveTime)
  return !!d && d > todayText() && !r.backed
}

/** 本地分档：接口忽略 phase 时用它兜底 */
function splitByPhase(arr) {
  const out = { active: [], upcoming: [] }
  arr.forEach((r) => out[isUpcomingRow(r) ? 'upcoming' : 'active'].push(r))
  return out
}

/** 「未到时间」行类型旁的灰字「MM-DD 起」 */
function startHintOf(row) {
  if (phase.value !== 'upcoming') return ''
  const d = dayOf(row?.leaveTime)
  return d ? `${d.slice(5, 10)} 起` : ''
}

function applySplit(all) {
  const sp = splitByPhase(all)
  rawRows.value = sortRows(sp[phase.value])
  phaseTotals.value = { active: sp.active.length, upcoming: sp.upcoming.length }
}

function rowsOf(res) {
  if (Array.isArray(res)) return res
  return res?.items || res?.list || res?.records || []
}

/** N 取接口 total；接口不回 total（裸数组）时退回本档条数 */
function totalOf(res, norm) {
  if (Array.isArray(res)) return norm.length
  const t = res?.total
  if (t === undefined || t === null || t === '') return norm.length
  const n = Number(t)
  return Number.isFinite(n) ? n : norm.length
}

/** 切换档位：其它筛选条件原样保留；接口忽略 phase 时纯本地切，不打请求 */
async function switchPhase(next) {
  if (phase.value === next) return
  phase.value = next
  if (phaseIgnored.value) applySplit(ignoredAll)
  else await reload()
}

/** 本机当前时间（YYYY-MM-DD HH:mm），「填写时间」默认值 */
function nowMinute() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

/**
 * 后端返回的 结构 → 列表行（camelCase / snake_case 都认；旧结构尽力兼容）。
 * category 缺失时由 type_code 推导。
 */
function normalizeRow(r) {
  const typeCode = r.typeCode || r.type_code || typeCodeOf(r.typeName || r.type_name || '') || ''
  const category = r.category || r.categoryCode || r.category_code || categoryOfType(typeCode)
  return {
    ...r,
    typeCode,
    category,
    categoryLabel: categoryLabelOf(category),
    typeLabel: typeLabelOf(typeCode) || r.typeName || r.type_name || '',
    personName: r.personName || r.person_name || r.name || '',
    position: r.position || '',
    location: r.location || r.place || '',
    reason: r.reason || '',
    leaveTime: r.leaveTime || r.leave_time || '',
    returnTime: r.returnTime || r.return_time || '',
    fillTime: r.fillTime || r.fill_time || r.updatedAt || r.updated_at || '',
    phone: r.phone || r.tel || '',
    manager: r.manager || '',
    remark: r.remark || '',
    rowColor: String(r.rowColor || r.row_color || '').toUpperCase(),
    orgId: r.orgId ?? r.org_id ?? null,
    orgName: r.orgName || r.org_name || '',
    /*：审核流字段（驼峰/下划线都认；后端未就绪时留空，显示层走本机兜底默认 PENDING） */
    reviewStatus: normReview(r.reviewStatus || r.review_status || r.reviewState || ''),
    reviewNote: r.reviewNote || r.review_note || '',
    reviewedBy: r.reviewedBy ?? r.reviewed_by ?? null,
    reviewedAt: r.reviewedAt || r.reviewed_at || '',
    /* 归队确认：backed=1 表示已归队（默认列表不含） */
    backed: r.backed === true || r.backed === 1 || String(r.backed) === '1' || String(r.backed) === 'true',
    backedAt: r.backedAt || r.backed_at || '',
    backedByName: r.backedByName || r.backed_by_name || ''
  }
}

/** 排序口径与后端一致：fill_time desc（最新填报在最上），同序按 id 倒序 */
function sortRows(arr) {
  return arr.slice().sort((a, b) => {
    const fa = String(a.fillTime || '')
    const fb = String(b.fillTime || '')
    if (fa !== fb) return fb.localeCompare(fa)
    return String(b.id ?? '').localeCompare(String(a.id ?? ''))
  })
}

/** 顶部筛选在前端再兜一次：后端即使不支持 types 多选，界面结果也正确 */
const filteredRows = computed(() => {
  const kw = keyword.value.trim()
  return rawRows.value.filter((r) => {
    // 归队状态：后端已按 backed 过滤，这里再兜一次（接口忽略该参数时界面仍正确）
    if (backedFilter.value === '0' && r.backed) return false
    if (backedFilter.value === '1' && !r.backed) return false
    if (categoryFilter.value && r.category !== categoryFilter.value) return false
    if (typeFilter.value.length && !typeFilter.value.includes(r.typeCode)) return false
    if (reviewFilter.value && reviewOf(r) !== reviewFilter.value) return false
    if (kw) {
      const hay = `${r.personName}${r.location}${r.manager}${r.reason}`
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

/**
 * 整行配色：**只渲染后端 rowColor**（RED＝今日归队 / YELLOW＝明日离队）。
 * 前端不再自行按时间推算颜色，避免和后端判定口径分叉。
 */
function rowClass({ row }) {
  //「未到时间」的行还没发生，不给红/黄整行底色
  if (phase.value === 'upcoming') return ''
  if (row.rowColor === 'RED') return 'row-red'
  if (row.rowColor === 'YELLOW') return 'row-yellow'
  return ''
}

/** 审核状态胶囊：只给审核方看非「已通过」的行（避免整表都是胶囊） */
function showReviewPill(row) {
  if (!canReview.value) return false
  return reviewOf(row) !== 'APPROVED'
}

/** 分队/技术组只能改本单位填的行 */
function isMine(row) {
  if (!canEdit.value) return false
  if (needUnitPick.value) return true
  if (row.orgId === undefined || row.orgId === null) return true
  return Number(row.orgId) === Number(auth.orgId)
}

async function loadOrgs() {
  try {
    const list = await orgApi.list()
    const arr = Array.isArray(list) ? list : list?.list || []
    if (arr.length) orgs.value = arr.map((o) => ({ id: o.id, name: o.name }))
  } catch (e) {
    /* 组织接口不可用时用内置单位 */
  }
}

function queryParams() {
  const [from, to] = dateRange.value && dateRange.value.length === 2 ? dateRange.value : ['', '']
  return {
    orgId: orgFilter.value === '' ? undefined : orgFilter.value,
    category: categoryFilter.value || undefined,
    types: typeFilter.value.length ? typeFilter.value.join(',') : undefined,
    from: from || undefined,
    to: to || undefined,
    keyword: keyword.value.trim() || undefined,
    // 归队状态：0＝在队（默认）/ 1＝已归队 / all＝全部
    backed: backedFilter.value || '0'
  }
}

function localQuery() {
  let arr = localStore.statuses().map(normalizeRow)
  const orgId = Number(orgFilter.value || 0)
  if (orgId) arr = arr.filter((r) => Number(r.orgId) === orgId)
  if (backedFilter.value === '0') arr = arr.filter((r) => !r.backed)
  if (backedFilter.value === '1') arr = arr.filter((r) => r.backed)
  return sortRows(arr)
}

async function reload() {
  loading.value = true
  loadError.value = ''
  if (fallbackMode.value) {
    ignoredAll = localQuery()
    allPhaseRows = ignoredAll
    applySplit(ignoredAll)
    loading.value = false
    void loadBackedCount()
    return
  }
  try {
    // 两档 N 都要显示 → 同一次并发取 active / upcoming（其它筛选条件一致）
    const base = queryParams()
    const [resActive, resUpcoming] = await Promise.all([
      personStatusApi.list({ ...base, phase: 'active' }),
      personStatusApi.list({ ...base, phase: 'upcoming' })
    ])
    const normActive = rowsOf(resActive).map(normalizeRow)
    const normUpcoming = rowsOf(resUpcoming).map(normalizeRow)
    // 有数据但一条都没有 新字段 → 后端还是旧结构，切本地兜底（否则保存的新字段会被丢掉）
    if (normActive.length && !normActive.some((r) => r.typeCode || r.category || r.leaveTime)) {
      fallbackMode.value = true
      loadError.value = '后端仍是旧结构（无 type_code / category / leave_time 字段）'
      ignoredAll = localQuery()
      allPhaseRows = ignoredAll
      applySplit(ignoredAll)
    } else {
      // 两档返回同一批 id → 接口还没支持 phase，退化成本地分档（界面口径不变）
      const ids = (arr) => arr.map((r) => String(r.id ?? '')).join(',')
      phaseIgnored.value =
        normActive.length > 0 && normActive.length === normUpcoming.length && ids(normActive) === ids(normUpcoming)
      allPhaseRows = [...normActive, ...normUpcoming]
      if (phaseIgnored.value) {
        ignoredAll = sortRows(normActive)
        applySplit(ignoredAll)
      } else {
        const cur = phase.value === 'upcoming' ? normUpcoming : normActive
        rawRows.value = sortRows(cur)
        phaseTotals.value = {
          active: totalOf(resActive, normActive),
          upcoming: totalOf(resUpcoming, normUpcoming)
        }
      }
    }
    if (!fallbackMode.value) fallbackMode.value = false
  } catch (e) {
    if (isNotReady(e)) {
      fallbackMode.value = true
      loadError.value = e?.message || '接口未就绪'
      ignoredAll = localQuery()
      allPhaseRows = ignoredAll
      applySplit(ignoredAll)
    } else {
      loadError.value = e?.message || '加载失败'
      rawRows.value = []
      allPhaseRows = []
    }
  } finally {
    loading.value = false
    void loadBackedCount()
  }
}

function onFilterChange() {
  // 分类/类型/关键字都是前端即时筛，不重新打接口；只有单位/日期变了才 reload
  if (fallbackMode.value) {
    ignoredAll = localQuery()
    applySplit(ignoredAll)
  }
}

async function retry() {
  fallbackMode.value = false
  await reload()
}

function clearLocal() {
  ElMessageBox.confirm('只清本机浏览器里的兜底数据（含人员信息与自定义列），不影响后端。继续？', '清空本地兜底数据', {
    type: 'warning',
    confirmButtonText: '清空',
    cancelButtonText: '取消'
  })
    .then(async () => {
      localStore.clearAll()
      await reload()
      ElMessage.success('已清空本地兜底数据')
    })
    .catch(() => {})
}

/* ————— 人员名册（选人） ————— */
const persons = ref([])
const rosterLoaded = ref(false)

async function loadPersons(orgId) {
  rosterLoaded.value = false
  const wantOrg = orgId ?? (needUnitPick.value ? formUnit.value : null) ?? orgFilter.value ?? auth.orgId
  try {
    const data = await personApi.list({ orgId: wantOrg || undefined, page: 1, size: 500 })
    const arr = data?.items || (Array.isArray(data) ? data : [])
    persons.value = arr.map((p) => ({
      id: p.id,
      name: p.name || '',
      position: p.position || '',
      idCard: p.idCard || p.id_card || ''
    }))
  } catch (e) {
    persons.value = localStore
      .persons()
      .filter((p) => !wantOrg || Number(p.orgId) === Number(wantOrg))
      .map((p) => ({ id: p.id, name: p.name, position: p.position || '', idCard: p.idCard || '' }))
  } finally {
    rosterLoaded.value = true
  }
}

/* ————— 新增 / 编辑（先选人，再填在外信息） ————— */
const formUnit = ref('')
const formVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const form = reactive({
  personId: null,
  location: '',
  typeCode: '',
  category: '',
  reason: '',
  leaveTime: '',
  returnTime: '',
  fillTime: '',
  phone: '',
  manager: '',
  remark: ''
})

const selectedPerson = computed(() => persons.value.find((p) => Number(p.id) === Number(form.personId)) || null)
const step2Disabled = computed(() => !form.personId)

function resetForm() {
  Object.assign(form, {
    personId: null,
    location: '',
    typeCode: '',
    category: '',
    reason: '',
    leaveTime: '',
    returnTime: '',
    fillTime: nowMinute(),
    phone: '',
    manager: '',
    remark: ''
  })
}

function openCreate() {
  editingId.value = null
  resetForm()
  loadPersons()
  formVisible.value = true
  if (needUnitPick.value) {
    formUnit.value = orgFilter.value || (orgs.value[0] ? orgs.value[0].id : '')
    loadPersons(formUnit.value)
  }

}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    personId: row.personId ?? row.person_id ?? null,
    location: row.location || '',
    typeCode: row.typeCode || '',
    category: row.category || categoryOfType(row.typeCode),
    reason: row.reason || '',
    leaveTime: row.leaveTime || '',
    returnTime: row.returnTime || '',
    fillTime: row.fillTime || nowMinute(),
    phone: row.phone || '',
    manager: row.manager || '',
    remark: row.remark || ''
  })
  loadPersons(row.orgId || undefined)
  formVisible.value = true
}

/**：中心/管理员切换单位后，重新拉该单位名册并清空已选人员 */
function onFormUnitChange(val) {
  form.personId = null
  form.position = ''
  form.idCard = ''
  loadPersons(val)
}

/** 选类型 → 自动确定分类，不需要用户再选一次 */
function onTypeChange(code) {
  form.category = categoryOfType(code)
}

function onPersonChange() {
  // 只读展示姓名/部职别/证件号，不需要写回表单
}

function buildPayload() {
  return {
    personId: form.personId,
    location: form.location,
    category: form.category || categoryOfType(form.typeCode),
    typeCode: form.typeCode,
    reason: form.reason,
    leaveTime: form.leaveTime,
    returnTime: form.returnTime,
    fillTime: form.fillTime || nowMinute(),
    phone: form.phone,
    manager: form.manager,
    remark: form.remark
  }
}

function saveLocal(payload) {
  const p = selectedPerson.value
  const local = {
    ...payload,
    personName: p?.name || '',
    position: p?.position || '',
    orgId: Number(orgFilter.value || auth.orgId) || null,
    orgName: orgNameOf(orgFilter.value || auth.orgId) || auth.orgName || '',
    /*：中心/管理员自己录入＝直接通过；分队/技术组提交＝待审核 */
    reviewStatus: needUnitPick.value ? 'APPROVED' : 'PENDING',
    reviewNote: ''
  }
  if (editingId.value) localUpdateStatus(editingId.value, local)
  else localCreateStatus(local)
}

async function save() {
  if (!persons.value.length) {
    ElMessage.warning('本单位名册为空：请先在『人员信息』里导入或新增人员')
    return
  }
  if (!form.personId) {
    ElMessage.warning('请先选择人员（人员来自本单位名册）')
    return
  }
  if (!form.typeCode) {
    ElMessage.warning('请选择在外类型（选类型会自动确定分类）')
    return
  }
  saving.value = true
  const payload = buildPayload()
  const isEdit = !!editingId.value
  try {
    if (fallbackMode.value) {
      saveLocal(payload)
    } else {
      let createdId = null
      try {
        const res = isEdit
          ? await personStatusApi.update(editingId.value, payload)
          : await personStatusApi.create(payload)
        createdId = res?.id ?? res?.data?.id ?? null
      } catch (e) {
        if (!isNotReady(e)) throw e
        fallbackMode.value = true
        loadError.value = e?.message || '接口未就绪'
        saveLocal(payload)
        formVisible.value = false
        ignoredAll = localQuery()
        allPhaseRows = ignoredAll
        applySplit(ignoredAll)
        ElMessage.warning('后端 接口未就绪，本条已存入本地兜底数据')
        return
      }
      // 回读校验：后端若仍在旧结构，新字段会被丢掉 → 删掉那条脏记录，改存本地兜底
      await reload()
      const roundTrip = (allPhaseRows.length ? allPhaseRows : rawRows.value).some(
        (r) =>
          (isEdit ? String(r.id) === String(editingId.value) : String(r.id) === String(createdId)) &&
          r.typeCode === payload.typeCode
      )
      if (!roundTrip) {
        const junkId = isEdit ? editingId.value : createdId
        if (junkId) {
          try {
            await personStatusApi.remove(junkId)
          } catch (e) {
            /* 清理失败不影响兜底保存 */
          }
        }
        fallbackMode.value = true
        loadError.value = '后端仍是旧结构，新字段（在外类型/离队时间等）无法保存'
        saveLocal(payload)
        ignoredAll = localQuery()
        allPhaseRows = ignoredAll
        applySplit(ignoredAll)
        ElMessage.warning('后端 接口未就绪：本条已存入本地兜底数据（脏记录已清理）')
        formVisible.value = false
        return
      }
    }
    formVisible.value = false
    await reload()
    ElMessage.success(isEdit ? '已保存' : '已新增')
    // 重提：被退回的记录由本单位改完即回 PENDING（后端负责清退回原因，本机痕迹同步清掉）
    if (isEdit && unitViewer.value) {
      const saved = rawRows.value.find((r) => String(r.id) === String(editingId.value))
      if (saved && reviewOf(saved) === 'REJECTED') {
        setReviewOverride(editingId.value, 'PENDING', '')
        await reload()
      }
    }
  } catch (e) {
    ElMessage.error(`保存失败：${e?.message || '未知错误'}`)
  } finally {
    saving.value = false
  }
}

async function removeRow(row) {
  try {
    await ElMessageBox.confirm(`删除「${row.personName || '该记录'}」这条在位状态？`, '删除', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch (e) {
    return
  }
  try {
    if (fallbackMode.value) {
      localDeleteStatus(row.id)
    } else {
      try {
        await personStatusApi.remove(row.id)
      } catch (e) {
        if (isNotReady(e)) {
          fallbackMode.value = true
          localDeleteStatus(row.id)
        } else {
          throw e
        }
      }
    }
    await reload()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(`删除失败：${e?.message || '未知错误'}`)
  }
}

/* ————— 导出（GET /api/person-status/export，表头与导入一致） ————— */
const exporting = ref(false)

function fallbackFileName(ext) {
  const d = todayText().replace(/-/g, '')
  return `人员在位状态-${d}.${ext}`
}

async function doExport() {
  exporting.value = true
  try {
    let res = null
    try {
      res = await personStatusApi.export(queryParams())
    } catch (e) {
      res = null
      if (!isNotReady(e)) throw e
    }
    if (res) {
      const blob = res.data
      const env = await envelopeFromBlob(blob)
      if (env && env.code !== 0) throw new Error(env.message || '导出被拒绝')
      const name = filenameFromDisposition(res.headers?.['content-disposition'], fallbackFileName('xlsx'))
      saveBlob(blob, name)
      if (typeof window !== 'undefined') {
        window.__personStatusLastExport = { source: 'backend', bytes: blob.size, filename: name }
      }
      ElMessage.success(`已导出 ${name}`)
      return
    }
    // 兜底：按 表头导出当前筛选结果
    const body = filteredRows.value.map((r) => [
      r.personName,
      r.typeLabel,
      r.location,
      r.reason,
      r.leaveTime,
      r.returnTime,
      r.phone,
      r.manager,
      r.remark
    ])
    const blob = buildCsvBlob([...STATUS_IMPORT_HEADERS], body)
    const name = fallbackFileName('csv')
    saveBlob(blob, name)
    if (typeof window !== 'undefined') {
      window.__personStatusLastExport = { source: 'local-fallback', bytes: blob.size, filename: name }
    }
    ElMessage.warning(`导出接口未就绪，已导出本地 CSV：${name}`)
  } catch (e) {
    ElMessage.error(`导出失败：${e?.message || '未知错误'}`)
  } finally {
    exporting.value = false
  }
}

/* ————— 导入更新（按姓名连接；必须先选具体单位） ————— */
const importVisible = ref(false)
const importFile = ref(null)
/** el-upload 的展示列表：重开弹窗要清空，否则会残留上一次选的文件 */
const uploadFiles = ref([])
const importing = ref(false)
const importResult = ref(null)

function openImport() {
  importVisible.value = true
  importFile.value = null
  uploadFiles.value = []
  importResult.value = null
}

function onFileChange(uploadFile) {
  importFile.value = uploadFile?.raw || null
}

/** 兜底导入：接口未就绪时前端自己解析 CSV，按姓名匹配本单位名册 */
async function localImport(file) {
  const orgId = Number(orgFilter.value)
  const text = await file.text()
  if (/\.xlsx$/i.test(file.name || '')) {
    return { error: 'xlsx 需要后端 导入接口就绪后再导入；当前请另存为 csv 再试' }
  }
  await loadPersons(orgId)
  const roster = persons.value
  const table = parseCsvText(text)
  if (!table.length) return { inserted: 0, updated: 0, skipped: 0, errors: [], local: true }
  const head = table[0].map((h) => String(h).trim())
  const col = (name) => head.findIndex((h) => h === name)
  const idx = {
    name: col('姓名'),
    type: col('在外类型'),
    location: col('在外地点'),
    reason: col('具体原因'),
    leave: col('离队时间'),
    ret: col('归队时间'),
    phone: col('联系电话'),
    manager: col('管理责任人'),
    remark: col('备注')
  }
  const errs = []
  let inserted = 0
  let updated = 0
  let skipped = 0
  if (idx.name < 0 || idx.type < 0) {
    return { error: '表头缺少必需的「姓名」或「在外类型」列' }
  }
  table.slice(1).forEach((cells, i) => {
    const rowNo = i + 2
    const cell = (k) => (idx[k] >= 0 ? String(cells[idx[k]] ?? '').trim() : '')
    const name = cell('name')
    if (!name) {
      skipped += 1
      return
    }
    const hits = roster.filter((p) => p.name === name)
    if (hits.length === 0) {
      errs.push({ row: rowNo, reason: '名册里找不到该姓名' })
      return
    }
    if (hits.length > 1) {
      errs.push({ row: rowNo, reason: '姓名不唯一（本单位名册里有同名人员）' })
      return
    }
    const typeCode = typeCodeOf(cell('type'))
    if (!typeCode) {
      errs.push({ row: rowNo, reason: `类型无法识别：${cell('type') || '（空）'}` })
      return
    }
    const person = hits[0]
    const payload = {
      personId: person.id,
      personName: person.name,
      position: person.position || '',
      category: categoryOfType(typeCode),
      typeCode,
      location: cell('location'),
      reason: cell('reason'),
      leaveTime: cell('leave'),
      returnTime: cell('ret'),
      fillTime: nowMinute(),
      phone: cell('phone'),
      manager: cell('manager'),
      remark: cell('remark'),
      orgId,
      orgName: orgNameOf(orgId)
    }
    const exist = localStore
      .statuses()
      .find((s) => Number(s.orgId) === orgId && Number(s.personId) === Number(person.id))
    if (exist) {
      localUpdateStatus(exist.id, payload)
      updated += 1
    } else {
      localCreateStatus(payload)
      inserted += 1
    }
  })
  return { inserted, updated, skipped, errors: errs, local: true }
}

async function submitImport() {
  if (!orgFilter.value) {
    ElMessage.warning('请先在顶部选择具体单位（「全部」不能导入）')
    return
  }
  if (!importFile.value) {
    ElMessage.warning('请先选择要导入的文件')
    return
  }
  importing.value = true
  importResult.value = null
  try {
    let result = null
    try {
      const res = await personStatusApi.import(importFile.value, orgFilter.value)
      // 后端未就绪时可能回 200 + 空 body，按「契约要求的四个数字」判别
      if (res && typeof res === 'object' && ('inserted' in res || 'updated' in res)) {
        result = {
          inserted: Number(res.inserted || 0),
          updated: Number(res.updated || 0),
          skipped: Number(res.skipped || 0),
          errors: Array.isArray(res.errors) ? res.errors : []
        }
      }
    } catch (e) {
      if (!isNotReady(e)) throw e
    }
    if (!result) {
      const local = await localImport(importFile.value)
      if (local.error) {
        ElMessage.error(local.error)
        return
      }
      result = local
      fallbackMode.value = fallbackMode.value || true
    }
    importResult.value = result
    if (!fallbackMode.value) await reload()
    else {
      ignoredAll = localQuery()
      allPhaseRows = ignoredAll
      applySplit(ignoredAll)
    }
    ElMessage.success(`导入完成：新增 ${result.inserted} / 更新 ${result.updated} / 失败 ${result.errors.length} 行`)
  } catch (e) {
    ElMessage.error(`导入失败：${e?.message || '未知错误'}`)
  } finally {
    importing.value = false
  }
}

/* ————— 左右箭头翻列（只滚这张表，固定悬浮在视口） ————— */
const tableRef = ref(null)
/** 一次滚一列宽：取当前可见列的平均宽度（退不到就用 120） */
function oneColumnWidth() {
  const widths = visibleColumns.value.map((c) => Number(c.width)).filter((n) => n > 0)
  if (!widths.length) return 120
  return Math.max(80, Math.round(widths.reduce((a, b) => a + b, 0) / widths.length))
}
const { canScrollLeft, canScrollRight, navVisible, navStyleLeft, navStyleRight, scrollOneColumn, bindScroller } =
  useTableScrollNav(tableRef, oneColumnWidth)

onMounted(async () => {
  // 列显隐按账号记忆：账号切换后才重新读本机设置
  hiddenCols.value = loadHiddenCols()
  reviewOverrides.value = lsGet(REVIEW_STORE_KEY, {}) || {}
  await loadOrgs()
  // 分队/技术组默认只看本单位；中心与管理员默认看全部单位
  if (auth.isUnit && auth.orgId) orgFilter.value = Number(auth.orgId)
  await reload()
  await bindScroller()
})

watch(visibleColumns, () => bindScroller())

defineExpose({
  rows: rawRows,
  filteredRows,
  fallbackMode,
  form,
  selectedPerson,
  reviewFilter,
  reviewOf,
  reviewLabelOf,
  pendingCount,
  visibleColumns,
  hiddenCols,
  // §44/§45 归队相关
  backedFilter,
  backedCount,
  // 相位分段
  phase,
  phaseTotals,
  phaseIgnored,
  switchPhase,
  colorFlagOf,
  canConfirmBack,
  confirmBack,
  reload
})
</script>

<style scoped>
.tab-body {
  padding-top: 2px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.tb-left,
.tb-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.f-cat {
  width: 128px;
}

.f-type {
  width: 210px;
}

.f-review {
  width: 142px;
}

.f-backed {
  width: 124px;
}

.f-org {
  width: 128px;
}

.f-range {
  width: 268px;
}

.f-keyword {
  width: 186px;
}

.legend {
  display: flex;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
  margin-bottom: 10px;
  font-size: 16px;
  color: #4e5969;
}

.lg-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.lg-dot {
  display: inline-block;
  width: 16px;
  height: 16px;
  border-radius: 4px;
  border: 1px solid #d0d6de;
}

.dot-y {
  background: #fff6c2;
}

.dot-r {
  background: #ffdfdc;
}

.notice {
  margin-bottom: 12px;
}

.err-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.form-hint {
  font-size: 16px;
  color: #4e5969;
  line-height: 1.7;
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.status-table {
  width: 100%;
}

/* 悬浮左右箭头：固定悬浮在视口垂直中央，横向贴表格左右边缘（left/right 由 useTableScrollNav 内联写入） */
.float-nav {
  position: fixed;
  z-index: 12;
  transform: translateY(-50%);
  width: 40px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  font-family: inherit;
  font-size: 16px;
  line-height: 1;
  color: #fff;
  background: rgba(31, 78, 121, 0.62);
  border: 1px solid rgba(255, 255, 255, 0.55);
  border-radius: 50%;
  box-shadow: 0 2px 8px rgba(15, 40, 64, 0.22);
  cursor: pointer;
  transition: background-color 0.15s ease, opacity 0.15s ease;
}

.float-nav:hover:not(:disabled) {
  background: rgba(31, 78, 121, 0.95);
}

.float-left {
  left: 8px;
}

.float-right {
  right: 8px;
}

/* 到两端淡出置灰 */
.float-nav.is-off,
.float-nav:disabled {
  opacity: 0.28;
  cursor: default;
  box-shadow: none;
}

/* ————— 相位分段控件（现在有变动 / 未到时间） ————— */
.phase-seg {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  margin-bottom: 12px;
  background: #eef1f5;
  border-radius: 999px;
}

.seg-btn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  padding: 0 20px;
  font-family: inherit;
  font-size: 17px;
  font-weight: 700;
  color: #4e5969;
  background: transparent;
  border: 1px solid transparent;
  border-radius: 999px;
  cursor: pointer;
  white-space: nowrap;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.seg-btn:hover {
  background: #e2e8f0;
  color: #1f4e79;
}

.seg-btn.on {
  background: var(--brand, #1f4e79);
  color: #fff;
}

.seg-btn.on:hover {
  background: var(--brand-dark, #16395b);
  color: #fff;
}

.seg-n {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 26px;
  height: 24px;
  padding: 0 7px;
  font-size: 16px;
  font-weight: 700;
  line-height: 1;
  border-radius: 999px;
  background: #fff;
  color: #1f4e79;
  font-variant-numeric: tabular-nums;
}

.seg-btn:not(.on) .seg-n {
  background: #dbe3ec;
  color: #1f2329;
}

/* 上下内边距 ≥12px；左右压到 6px，1366 下 12 列仍不横向滚动 */
.status-table :deep(td.el-table__cell),
.status-table :deep(th.el-table__cell) {
  padding: 12px 4px;
}

.status-table :deep(.cell) {
  padding: 0 2px;
  line-height: 1.5;
}

/* 序号 */
.cell-idx {
  display: inline-block;
  min-width: 24px;
  font-variant-numeric: tabular-nums;
  color: #6b7686;
}

.cell-name {
  display: flex;
  flex-direction: column;
  gap: 1px;
  font-weight: 600;
  color: #1f2329;
  min-width: 0;
}

/* §44.1/§44.5 行内文字标识：红行「今日归队」、黄行「明日离队」（姓名单元格小字） */
.row-flag {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  font-size: 17px;
  font-weight: 700;
  line-height: 1.5;
  padding: 1px 10px;
  border-radius: 999px;
  white-space: nowrap;
}

.flag-red {
  background: #fdeceb;
  color: #c02015;
  border: 1px solid #f3b9b4;
}

.flag-yellow {
  background: #fff8d6;
  color: #8a6100;
  border: 1px solid #ecd489;
}

.cell-text {
  display: block;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  line-height: 1.5;
}

/* 数字/时间：17px + tabular-nums */
.cell-num {
  display: block;
  font-size: 17px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  line-height: 1.5;
}

.cell-time {
  display: flex;
  flex-direction: column;
  font-variant-numeric: tabular-nums;
  line-height: 1.35;
}

.cell-time .t-date {
  font-size: 17px;
  white-space: nowrap;
}

.cell-time .t-time {
  font-size: 16px;
  color: #5b6472;
  white-space: nowrap;
}

.cat-tag {
  display: inline-flex;
  align-items: center;
  font-size: 17px;
  font-weight: 700;
  line-height: 1.6;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid transparent;
  white-space: nowrap;
}

.cat-in {
  background: #e7f7ed;
  color: #1a7f45;
  border-color: #b7e3c7;
}

.cat-absent {
  background: #fff3e6;
  color: #c25e00;
  border-color: #ffd8a8;
}

.cat-other {
  background: #f1f3f6;
  color: #5b6472;
  border-color: #dde2e9;
}

.op-cell {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-wrap: wrap;
  row-gap: 2px;
  white-space: nowrap;
}

.op-cell :deep(.el-button) {
  font-size: 16px;
  padding: 0 1px;
}

.op-cell :deep(.el-button + .el-button) {
  margin-left: 0;
}

/* 归队确认：红行上的醒目主按钮（实心，字号跟正文一致） */
.op-cell :deep(.btn-back) {
  font-size: 16px;
  font-weight: 700;
  padding: 3px 10px;
  border-radius: 6px;
}

.type-tag {
  font-size: 19px;
  font-weight: 600;
  color: #1f2329;
  white-space: nowrap;
}

/* ————— 工具栏「待审核 N」徽章：仅中心/管理员可见，N>0 时高亮，点它筛出待审核 ————— */
.pending-badge {
  display: inline-flex;
  align-items: center;
  font-size: 17px;
  font-weight: 700;
  line-height: 1.6;
  padding: 1px 12px;
  border-radius: 999px;
  border: 1px solid transparent;
  white-space: nowrap;
  cursor: pointer;
  font-variant-numeric: tabular-nums;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.pending-badge.has-pending {
  background: #fff3e6;
  color: #c25e00;
  border-color: #ffb457;
}

.pending-badge.has-pending:hover {
  background: #ffe7cd;
}

.pending-badge.no-pending {
  background: #f2f4f7;
  color: #7a8290;
  border-color: #e0e5eb;
}

/* 退回原因：填报单位视角的小字 */
.rev-note {
  font-size: 16px;
  line-height: 1.4;
  color: #d93026;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 100%;
}

.rj-tip {
  font-size: 17px;
  color: #4e5969;
  line-height: 1.75;
  margin-bottom: 12px;
}

/* ————— 表格美化：表头渐变蓝 + 深蓝粗体、斑马纹、悬停高亮、行高 ≥56px ————— */
.status-table :deep(th.el-table__cell) {
  background: linear-gradient(180deg, #eaf2fb 0%, #d8e6f5 100%);
  color: #10395c;
  font-weight: 700;
  font-size: 17px;
}

.status-table :deep(td.el-table__cell) {
  height: 56px;
  font-size: 17px;
}

.status-table :deep(.el-table__body tr.el-table__row) {
  height: 56px;
}

.status-table :deep(.el-table__body tr.el-table__row--striped > td.el-table__cell) {
  background: #fafbfc;
}

.status-table :deep(.el-table__body tr.el-table__row:hover > td.el-table__cell) {
  background: #eef6ff;
}

/* 红/黄行左侧 4px 色条保留（.personnel-page 全局规则里的 box-shadow 仍在，这里再兜一次） */
.status-table :deep(tr.row-red > td.el-table__cell:first-child) {
  box-shadow: inset 4px 0 0 #d93026;
}

.status-table :deep(tr.row-yellow > td.el-table__cell:first-child) {
  box-shadow: inset 4px 0 0 #e09a1b;
}

/* 类型列：彩色圆点（五色） */
.type-tag {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  /* 放不下时「MM-DD 起」换到第二行，绝不溢出到隔壁单元格 */
  flex-wrap: wrap;
  justify-content: center;
  row-gap: 0;
}

.tp-dot {
  flex: 0 0 10px;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: #9aa4b2;
  box-shadow: 0 0 0 2px rgba(255, 255, 255, 0.9);
}

.tp-trip {
  background: #2f7fd0;
}

.tp-secondment {
  background: #7b5cd6;
}

.tp-leave {
  background: #12a15c;
}

.tp-training {
  background: #e0921a;
}

.tp-hospital {
  background: #d93026;
}

.tp-text {
  white-space: nowrap;
}

/*「未到时间」：类型旁灰字「MM-DD 起」 */
.tp-start {
  font-size: 16px;
  font-weight: 600;
  color: #7a8290;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

/* 审核状态小胶囊 */
.rev-pill {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  font-size: 17px;
  font-weight: 700;
  line-height: 1.5;
  padding: 1px 10px;
  border-radius: 999px;
  border: 1px solid transparent;
  white-space: nowrap;
}

.rev-pending {
  background: #fff3e6;
  color: #c25e00;
  border-color: #ffd8a8;
}

.rev-rejected {
  background: #fdeceb;
  color: #c02015;
  border-color: #f3b9b4;
}

.rev-approved {
  background: #e7f7ed;
  color: #1a7f45;
  border-color: #b7e3c7;
}

/* 左右固定列：表格内部横向滚动时姓名/操作仍然可见 */
.status-table :deep(th.pin-l1),
.status-table :deep(td.pin-l1),
.status-table :deep(th.pin-r1),
.status-table :deep(td.pin-r1) {
  position: sticky;
  z-index: 3;
}

.status-table :deep(th.pin-l1),
.status-table :deep(th.pin-r1) {
  z-index: 4;
  /* 固定列底色必须不透明，否则横向滚动时会透出后面的单元格 */
  background: linear-gradient(180deg, #eaf2fb 0%, #d8e6f5 100%);
}

.status-table :deep(td.pin-l1),
.status-table :deep(td.pin-r1) {
  background: #fff;
}

/* 固定列也要跟着斑马纹 / 悬停走，否则首末列永远白 -> 斑马纹断裂 */
.status-table :deep(tr.el-table__row--striped > td.pin-l1),
.status-table :deep(tr.el-table__row--striped > td.pin-r1) {
  background: #fafbfc;
}

.status-table :deep(tr.el-table__row:hover > td.pin-l1),
.status-table :deep(tr.el-table__row:hover > td.pin-r1) {
  background: #eef6ff;
}

/* 红/黄行的左侧 4px 色条：与固定列阴影合并，别把阴影吃掉 */
.status-table :deep(tr.row-red > td.pin-l1) {
  box-shadow: inset 4px 0 0 #d93026, 2px 0 4px -2px rgba(31, 78, 121, 0.28);
}

.status-table :deep(tr.row-yellow > td.pin-l1) {
  box-shadow: inset 4px 0 0 #e09a1b, 2px 0 4px -2px rgba(31, 78, 121, 0.28);
}

.status-table :deep(td.pin-l1),
.status-table :deep(th.pin-l1) {
  left: 0;
  box-shadow: 2px 0 4px -2px rgba(31, 78, 121, 0.28);
}

.status-table :deep(td.pin-r1),
.status-table :deep(th.pin-r1) {
  right: 0;
  box-shadow: -2px 0 4px -2px rgba(31, 78, 121, 0.28);
}

/* ————— 弹窗 ————— */
.dp {
  display: block;
  width: 100%;
}

.form-roster-empty {
  margin-bottom: 14px;
}

.person-readonly {
  display: grid;
  grid-template-columns: 0.8fr 0.9fr 1.5fr;
  gap: 10px;
  margin: 0 0 16px 148px;
  padding: 12px 14px;
  background: #f7f9fc;
  border: 1px solid #e3e9f2;
  border-radius: 8px;
}

.pro-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.pro-label {
  font-size: 16px;
  color: #6b7480;
}

.pro-value {
  font-size: 19px;
  font-weight: 600;
  color: #1f2329;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.pro-value.mono {
  font-size: 17px;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.2px;
}

.type-radios {
  display: flex;
  flex-direction: column;
  gap: 6px;
  align-items: flex-start;
}

.type-row {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.type-row-label {
  font-size: 16px;
  font-weight: 700;
  color: #1f4e79;
  background: #eaf1f8;
  border-radius: 6px;
  padding: 2px 10px;
  min-width: 64px;
  text-align: center;
}

/* ————— 导入 ————— */
.imp-tip {
  font-size: 16px;
  color: #4e5969;
  line-height: 1.75;
  margin-bottom: 10px;
}

.imp-warn,
.imp-org {
  margin-bottom: 12px;
}

.imp-org {
  font-size: 17px;
  color: #1f2329;
}

.imp-upload {
  margin-bottom: 12px;
}

.imp-upload-text {
  font-size: 17px;
  color: #4e5969;
  line-height: 1.8;
  padding: 10px 0;
}

.imp-result {
  border: 1px solid #e3e9f2;
  background: #f7f9fc;
  border-radius: 8px;
  padding: 12px 14px;
}

.imp-line {
  font-size: 19px;
  font-weight: 700;
  color: #1f4e79;
  font-variant-numeric: tabular-nums;
}

.imp-errors {
  margin-top: 8px;
}

.imp-err-list {
  margin: 0;
  padding-left: 20px;
  font-size: 17px;
  line-height: 1.8;
  color: #b3261e;
}

.imp-src {
  margin-top: 6px;
  font-size: 16px;
  color: #6b7480;
}

.empty-state {
  padding: 32px 0;
  text-align: center;
}

.empty-icon {
  display: block;
  width: 52px;
  height: 52px;
  margin: 0 auto 10px;
  color: #b6c0cc;
}

.empty-text {
  font-size: 19px;
  font-weight: 600;
  color: #1f2329;
  margin-bottom: 6px;
}

.empty-hint {
  font-size: 16px;
  color: #6b7480;
}
</style>

<style>
/* 弹窗 append-to-body 后 scoped 选择器失效，这里用全局类名限定作用域：
   1366×768 下整窗不超屏、正文区内部滚动、底部按钮始终可见。 */
.el-dialog.status-form-dialog .el-dialog__body {
  max-height: 60vh;
  overflow-y: auto;
  padding: 12px 20px;
}

.el-dialog.status-form-dialog .el-form-item {
  margin-bottom: 12px;
}

.el-dialog.import-dialog .el-dialog__body {
  max-height: 62vh;
  overflow-y: auto;
}
</style>
