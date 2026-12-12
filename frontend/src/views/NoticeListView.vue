<template>
  <AppLayout>
    <!-- 左：表格主体；右：记事本（窄屏自动收成 36px 竖条，见 NotepadPanel） -->
    <div class="page-wrap page-wrap--list">
      <el-card shadow="never" class="card" :body-style="cardBodyStyle">
        <!-- 顶部：Tab + 筛选 + 操作 -->
        <div class="bar">
          <div class="tabs">
            <a
              v-for="t in TABS"
              :key="t.value"
              :class="['tab', { on: tab === t.value }]"
              @click="changeTab(t.value)"
              >{{ t.label }}</a
            >
          </div>

          <div v-if="tab !== 'routine'" class="filters" data-testid="list-toolbar">
            <!-- 长期/短期：改成分段按钮（与右侧「简略/详细」同一视觉语言），
                 多选（两个都选=不限），都不选也等于不限 -->
            <div class="wt-wrap" data-testid="worktype-filter">
              <span class="wt-label">期限</span>
              <el-checkbox-group v-model="workTypes" class="wt" @change="onFilterChange">
                <el-checkbox-button value="LONG">长期</el-checkbox-button>
                <el-checkbox-button value="SHORT">短期</el-checkbox-button>
              </el-checkbox-group>
            </div>

            <el-radio-group v-model="view" @change="onFilterChange">
              <el-radio-button value="simple">简略</el-radio-button>
              <el-radio-button value="full">详细</el-radio-button>
            </el-radio-group>

            <!-- 部门级与技术组专用 —— 只看本单位还没点「受理」的通知 -->
            <el-checkbox v-if="auth.isUnit" v-model="unacceptedOnly" @change="onFilterChange">
              只看未受理
            </el-checkbox>

            <el-input
              v-model="keyword"
              placeholder="搜索标题 / 正文 / 批注"
              clearable
              class="search"
              data-testid="notice-search"
              @keyup.enter="onSearch"
              @clear="onFilterChange"
            />

            <!-- 搜索框输入后点「查找」（或直接回车）才发起查询，避免边打字边请求 -->
            <el-button type="primary" plain :loading="loading" data-testid="notice-search-btn" @click="onSearch">
              查找
            </el-button>

            <el-button :loading="loading" @click="onFilterChange">刷新</el-button>
            <!--：按需下载到本机 —— 点一下才启用，不点完全不影响正常使用 -->
            <el-button
              :loading="offline.saving"
              :type="offline.enabled ? 'success' : 'default'"
              plain
              data-testid="offline-btn"
              @click="onOfflineClick"
            >
              {{ offline.saving ? (offline.progress || '下载中…') : offline.enabled ? '离线已备 ' + offline.savedAt.slice(5) : '离线可用' }}
            </el-button>
            <!-- 回收站入口（仅 HQ/ADMIN） -->
            <el-button v-if="auth.canManageNotices" @click="goRecycle">回收站</el-button>
            <!-- 值班日记导出 -->
            <el-button v-if="auth.isCamp" :loading="diaryExporting" @click="onExportDiary">导出值班日记</el-button>
            <!-- 分队/技术组也能录入（保存为 PRIVATE，仅自己可见） -->
            <el-button v-if="auth.canCreateNotice" type="primary" @click="goNew">+ 录入通知</el-button>
          </div>
        </div>

        <div v-if="tab !== 'routine'" class="status-line">
          <span class="total">共 {{ total }} 条</span>
          <span class="sort-hint" :title="sortHintTitle">{{ sortHintText }}</span>
          <span v-if="lastUpdated" class="muted">· 更新于 {{ lastUpdated }}</span>
          <!-- 轮询间隔按作息动态显示（15 秒 / 60 秒 / 夜间静默） -->
          <span class="muted" data-testid="poll-text">· {{ pollText }}</span>
          <span v-if="silentError" class="warn">· 自动刷新失败：{{ silentError }}</span>
        </div>

        <!-- 第 19.1/19.2 节：勾选数 > 0 时出现的批量操作条 -->
        <div v-if="selectedCount > 0" class="batch-bar" data-testid="batch-bar">
          <span class="batch-count">已选 <b>{{ selectedCount }}</b> 条</span>

          <a
            v-if="canSelectAllAcrossPages"
            class="batch-link"
            :class="{ disabled: crossLoading }"
            data-testid="select-all-across"
            @click="selectAllAcrossPages"
            >{{ crossLoading ? '正在取全部 id…' : `选择全部 ${total} 条` }}</a
          >

          <template v-if="auth.canManageNotices">
            <el-button type="success" :loading="batchBusy === 'complete'" :disabled="batchDisabled" @click="runBatch('complete')"
              >批量完成</el-button
            >
            <el-button type="warning" plain :loading="batchBusy === 'uncomplete'" :disabled="batchDisabled" @click="runBatch('uncomplete')"
              >批量撤回完成</el-button
            >
            <el-button type="primary" plain :loading="batchBusy === 'remind'" :disabled="batchDisabled" @click="runBatch('remind')"
              >批量提醒下级</el-button
            >
            <el-button type="danger" :loading="batchBusy === 'delete'" :disabled="batchDisabled" @click="runBatch('delete')"
              >批量删除</el-button
            >
          </template>

          <template v-else-if="auth.isUnit">
            <el-button type="primary" :loading="batchBusy === 'accept'" :disabled="batchDisabled" @click="runBatch('accept')"
              >批量受理</el-button
            >
            <el-button type="success" :loading="batchBusy === 'unit-complete'" :disabled="batchDisabled" @click="runBatch('unit-complete')"
              >批量完成本单位</el-button
            >
            <el-button
              type="warning"
              plain
              :loading="batchBusy === 'unit-uncomplete'"
              :disabled="batchDisabled"
              @click="runBatch('unit-uncomplete')"
              >批量撤回本单位完成</el-button
            >
          </template>

          <el-button link type="info" data-testid="clear-selection" @click="clearSelection()">取消选择</el-button>

          <span v-if="overBatchLimit" class="batch-over">单次最多 {{ BATCH_MAX }} 条，当前已选 {{ selectedCount }} 条，请分批处理</span>
        </div>

        <!-- 「经常性工作」Tab 内是列表（不是通知表格），单独组件承载 -->
        <RoutineTaskPanel v-if="tab === 'routine'" />

        <el-table
          v-else
          ref="tableRef"
          v-loading="loading"
          :data="displayItems"
          :class="['notice-table', view === 'full' ? 'is-full' : 'is-simple']"
          row-key="id"
          border
          stripe
          :row-class-name="rowClassName"
          @header-dragend="onHeaderDragend"
          @select="onSelect"
          @select-all="onSelectAll"
        >
          <!-- 勾选列（48px），表头 checkbox = 当前页全选/全不选 -->
          <el-table-column type="selection" width="48" :resizable="false" class-name="col-sel" label-class-name="col-sel" />
          <template #empty>
            <div class="empty-state">
              <svg class="empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
                <rect x="9" y="14" width="46" height="38" rx="5" stroke="currentColor" stroke-width="2.6" />
                <path d="M9 25h46" stroke="currentColor" stroke-width="2.6" />
                <path d="M18 33h12M18 41h20" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" />
                <circle cx="45" cy="33" r="3" fill="currentColor" />
              </svg>
              <div class="empty-text">暂无通知</div>
              <div class="empty-hint">
                {{ keyword ? '换个关键词试试，或清空搜索条件' : '当前分类下没有记录，切换「全部」查看或点右上角「+ 录入通知」' }}
              </div>
            </div>
          </template>

          <el-table-column label="序号" prop="seq" :width="colW.seq" align="center">
            <template #default="{ row }">
              <span class="num">{{ row.seq }}</span>
            </template>
          </el-table-column>

          <el-table-column label="标题" prop="title" :width="colW.title">
            <template #default="{ row }">
              <div class="title-line">
                <span v-if="row.pinned" class="tag-pin" title="已置顶：本账号置顶的通知排在最前">置顶</span>
                <!-- 备注触发后除写备注者外都显示「有改动」，打开详情即清 -->
                <span v-if="showChanged(row)" class="tag-changed" data-testid="tag-changed" title="有备注改动，打开详情后该标记自动清除">有改动</span>
                <span class="title-text">{{ row.title }}</span>
              </div>
              <div class="tag-line">
                <span v-if="row.complete" class="tag-done">已完成</span>
                <span :class="row.workType === 'LONG' ? 'tag-long' : 'tag-short'">{{ workTypeText(row.workType) }}</span>
                <span class="tag-run">{{ row.category || '未分类' }}</span>
                <span v-if="row.workTypeChanged" class="tag-overdue">归类已变化</span>
                <!-- 可见催办条数 > 0 才占位，样式与现有 tag 一致 -->
                <span v-if="urgedCount(row) > 0" class="tag-run tag-urge" data-testid="tag-urge">已催办 {{ urgedCount(row) }} 次</span>
                <!-- 领导一眼看出这条自己批示过没有 -->
                <span
                  v-if="auth.isVisitor"
                  :class="hasMyAnnotation(row) ? 'tag-done' : 'tag-none'"
                  data-testid="tag-annotated"
                >{{ hasMyAnnotation(row) ? '已批示' : '未批示' }}</span>
              </div>
            </template>
          </el-table-column>

          <!-- 详细模式：通知内容列＝全表最宽列（占主体），最多 6 行，悬浮看全文 -->
          <el-table-column
            v-if="view === 'full'"
            label="通知内容"
            prop="content"
            :width="colW.content"
            class-name="cell-content"
          >
            <template #default="{ row }">
              <!-- 去掉正文的悬浮预览框（鼠标悬停弹出的“全文”浮层），只保留单元格内文本 -->
              <!--：详细模式下正文过长时自动折叠（超过半屏可展开/折叠，折叠态框内可滚动） -->
              <div
                class="content-box"
                :class="{ long: contentLong[row.id], open: contentOpen[row.id] }"
              >
                <div class="content-inner" :ref="(el) => setContentRef(row.id, el)">
                  <TimeText :text="row.content || '（无正文）'" />
                </div>
              </div>
              <div v-if="contentLong[row.id]" class="content-actions">
                <el-button
                  link
                  type="primary"
                  data-testid="list-content-toggle"
                  @click.stop="toggleListContent(row.id)"
                >{{ contentOpen[row.id] ? '折叠 ▲' : '展开全文 ▼' }}</el-button>
              </div>
            </template>
          </el-table-column>

          <!-- 第 55.6 / 57.1 节：批注列＝该行可见的 row.annotations，按级别分组全部展开（中心级 → 部门级 → 技术组），
               组内每行 `姓名：内容`；note 已由后端合成为 annotations 里的一条（isNote: true），
               这里不再有单独的前置行；无批注不占位、不做条数折叠 -->
          <el-table-column label="批注" :width="colW.note" class-name="cell-note">
            <template #default="{ row }">
              <div class="note-cell" :data-testid="`row-annotations-${row.id}`">
                <template v-for="g in annotationGroupsOf(row)" :key="g.level">
                  <div class="an-level" :data-testid="`row-annotation-group-${g.level}`">{{ g.text }}</div>
                  <div
                    v-for="line in g.rows"
                    :key="line.key"
                    :class="['note-clamp', { 'note-origin': g.level === 'HQ', mine: line.mine }]"
                    :title="line.text"
                  >
                    <TimeText :text="line.text" />
                  </div>
                </template>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="时间节点" prop="node" :width="colW.node" class-name="cell-node">
            <template #header>
              <span class="th-sort" :class="{ 'is-default': sortState === 'default' }" :title="sortHintTitle" @click="toggleNodeSort">
                时间节点
                <span class="arrows" :class="{ neutral: sortState === 'default' }">
                  <svg class="arw" :class="{ on: sortState === 'asc' }" width="11" height="7" viewBox="0 0 10 7" aria-hidden="true">
                    <path d="M5 0 10 7H0z" fill="currentColor" />
                  </svg>
                  <svg class="arw" :class="{ on: sortState === 'desc' }" width="11" height="7" viewBox="0 0 10 7" aria-hidden="true">
                    <path d="M5 7 0 0h10z" fill="currentColor" />
                  </svg>
                </span>
                <span v-if="sortState === 'default' && view === 'simple'" class="sort-default">默认</span>
              </span>
            </template>
            <!-- 该通知的全部节点逐行列出（不再用「共 N 个节点」角标概括），
                 每个节点按后端 nodes[].nodeRedFlag 独立标红 -->
            <template #default="{ row }">
              <div v-if="rowNodes(row).length" class="nodes">
                <div v-for="n in rowNodes(row)" :key="n.id" class="node-row">
                  <div class="node-line">
                    <!--：主界面可直接勾选节点（详情页之外的第二入口），领导只读 -->
                    <button
                      type="button"
                      class="node-mark node-mark-btn"
                      :class="{ done: n.done, pending: !!nodePending[n.id] }"
                      :disabled="auth.isVisitor || !!nodePending[n.id]"
                      :title="auth.isVisitor ? '领导账号只读，不能勾选节点' : n.done ? '点击取消完成' : '点击标记完成'"
                      data-testid="node-toggle"
                      @click.stop="toggleNodeInList(row, n)"
                    >{{ n.done ? '☑' : '☐' }}</button>
                    <span :class="[isNodeRed(n, row) ? 'node-flag' : 'node-time', view === 'full' ? 'node-two' : '']">
                      <template v-if="view === 'full'">
                        <span class="nl">{{ formatDate(n.nodeTime) }}</span>
                        <span class="nl">{{ formatTime(n.nodeTime) }}</span>
                      </template>
                      <template v-else>{{ formatDateTime(n.nodeTime) }}</template>
                    </span>
                  </div>
                  <div v-if="n.label" class="nl-lb" :title="n.label">{{ n.label }}</div>
                </div>
              </div>
              <div v-else class="node-time muted">无节点</div>
              <div v-if="row.overdue" class="node-meta">
                <span class="tag-overdue">已逾期</span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="录入时间" prop="createdAt" :width="colW.created">
            <template #default="{ row }">
              <template v-if="view === 'full'">
                <div class="created-line num" :title="formatDateTime(row.createdAt)">{{ formatDate(row.createdAt) }}</div>
                <div class="created-line num">{{ formatTime(row.createdAt) }}</div>
              </template>
              <span v-else class="muted num">{{ formatDateTime(row.createdAt) }}</span>
            </template>
          </el-table-column>


          <!-- 无内容填充列（min-width 吸收剩余宽度）：把别的列拖窄时右端不会断裂 -->
          <el-table-column prop="__fill__" label="" :min-width="FILL_MIN" align="center" :resizable="false" class-name="col-fill" label-class-name="col-fill" />

          <el-table-column label="操作" prop="ops" :width="colW.ops" fixed="right">
            <template #default="{ row }">
              <div class="ops" data-testid="row-ops">
                <el-button class="op-btn" type="primary" plain @click="goDetail(row)">详情</el-button>
                <!-- 仅领导（GUEST）在「详情」之后多一个「批示」入口；其它角色不渲染 -->
                <el-button
                  v-if="auth.isVisitor"
                  class="op-btn"
                  type="warning"
                  plain
                  data-testid="row-approve"
                  @click="openApprove(row)"
                  >批示</el-button
                >
                <!-- 催办从详情页搬到主界面，仅领导（GUEST）可见 -->
                <el-button
                  v-if="auth.isVisitor"
                  class="op-btn"
                  type="danger"
                  plain
                  data-testid="row-urge"
                  @click="openUrge(row)"
                  >催办</el-button
                >

                <template v-if="tab !== 'done'">
                  <template v-if="auth.canManageNotices">
                    <el-button class="op-btn" type="success" :loading="busyId === row.id" @click="doComplete(row)">已完成</el-button>
                  </template>
                  <template v-else-if="auth.isUnit">
                    <el-button
                      v-if="canAccept(row)"
                      class="op-btn"
                      type="primary"
                      :loading="busyId === row.id"
                      @click="doAccept(row)"
                      >受理</el-button
                    >
                    <el-button
                      v-else-if="canUnitComplete(row)"
                      class="op-btn"
                      type="success"
                      :loading="busyId === row.id"
                      @click="doUnitComplete(row)"
                      >完成</el-button
                    >
                    <span v-else class="muted small">本单位{{ myStatusText(row) }}</span>
                  </template>
                </template>

                <template v-else>
                  <el-button
                    v-if="auth.canManageNotices"
                    class="op-btn"
                    type="warning"
                    plain
                    :loading="busyId === row.id"
                    @click="doUncomplete(row)"
                    >撤回完成</el-button
                  >
                  <el-button
                    v-else-if="auth.isUnit && myStatus(row) === 'DONE'"
                    class="op-btn"
                    type="warning"
                    plain
                    :loading="busyId === row.id"
                    @click="doUnitUncomplete(row)"
                    >撤回完成</el-button
                  >
                </template>
              </div>
              <div v-if="auth.canManageNotices && row.unitSummary" class="unit-summary">{{ row.unitSummary }}</div>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="tab !== 'routine'" class="pager">
          <el-pagination
            v-model:current-page="page"
            v-model:page-size="size"
            :total="total"
            :page-sizes="[20, 50, 100]"
            layout="total, sizes, prev, pager, next, jumper"
            background
            @current-change="onPageChange"
            @size-change="onSizeChange"
          />
        </div>
      </el-card>

      <NotepadPanel />
    </div>

    <!-- 右下角固定悬浮「+ 录入通知」：仅 auth.canCreateNotice 时出现，悬停展开文字 -->
    <button
      v-if="auth.canCreateNotice"
      type="button"
      class="fab-create"
      title="录入通知"
      data-testid="notice-fab-create"
      :style="FAB_STYLE"
      @click="goNew"
    >
      <span class="fab-plus">+</span>
      <span class="fab-label">录入通知</span>
    </button>

    <!-- 领导「批示」弹窗 —— 左：通知详情（只读，无勾选框）；右：批注区（写批示）。
         弹窗内不提供任何处理类动作（完成 / 受理 / 撤回 / 提醒 / 置顶 / 编辑 / 删除）。 -->
    <el-dialog
      v-model="approveVisible"
      title="批示"
      width="1220px"
      top="4vh"
      destroy-on-close
      class="approve-dialog"
      data-testid="approve-dialog"
    >
      <div v-loading="approveLoading" class="approve-body">
        <div class="approve-left" data-testid="approve-left">
          <div class="ap-title" data-testid="approve-title">{{ approveDetail?.title || '（无标题）' }}</div>
          <div class="ap-tags">
            <span :class="approveDetail?.workType === 'LONG' ? 'tag-long' : 'tag-short'">{{
              workTypeText(approveDetail?.workType)
            }}</span>
            <span class="tag-run">{{ subTypeText(approveDetail?.workTypeSub) }}</span>
            <span class="tag-run">{{ approveDetail?.category || '未分类' }}</span>
            <span v-if="approveDetail?.complete" class="tag-done">已完成</span>
            <span v-if="approveDetail?.overdue" class="tag-overdue">已逾期</span>
          </div>
          <div class="ap-meta muted">录入时间：{{ formatDateTime(approveDetail?.createdAt) }}</div>

          <div class="ap-subtitle">通知正文</div>
          <div class="ap-content pre-wrap" data-testid="approve-content">
            <TimeText :text="approveDetail?.content || '（无正文）'" />
          </div>

          <div class="ap-subtitle">时间节点<span class="muted small">（只读）</span></div>
          <div v-if="approveNodes.length" class="ap-nodes" data-testid="approve-nodes">
            <div v-for="n in approveNodes" :key="n.id" class="ap-node">
              <span class="ap-node-mark" :class="{ done: n.done }">{{ n.done ? '☑' : '☐' }}</span>
              <span :class="['ap-node-time', { 'node-red': isNodeRed(n, approveDetail) }]">{{
                formatDateTime(n.nodeTime)
              }}</span>
              <span v-if="n.label" class="ap-node-label">· {{ n.label }}</span>
            </div>
          </div>
          <div v-else class="muted">无时间节点</div>
        </div>

        <div class="approve-right" data-testid="approve-right">
          <div class="ap-subtitle">批注</div>
          <div v-if="approveGroups.length" class="ap-annotations" data-testid="approve-annotations">
            <div v-for="g in approveGroups" :key="g.level" class="ap-group">
              <div class="ap-level">{{ g.text }}</div>
              <div v-for="a in g.rows" :key="a.key" class="ap-ann" :class="{ mine: a.mine }">
                <div class="ap-ann-head">
                  <span v-if="a.name" class="ap-ann-who">{{ a.name }}</span>
                  <span v-if="a.mine" class="ap-ann-self">（我）</span>
                  <span v-if="a.time" class="ap-ann-time">{{ a.time }}</span>
                </div>
                <div class="ap-ann-content"><TimeText :text="a.content" /></div>
              </div>
            </div>
          </div>
          <div v-else class="muted ap-empty" data-testid="approve-annotations-empty">还没有批注</div>

          <el-input
            v-model="approveDraft"
            type="textarea"
            :rows="14"
            class="ap-input"
            maxlength="2000"
            show-word-limit
            resize="vertical"
            placeholder="填写批示（留空保存＝删除自己那条）"
            data-testid="approve-input"
          />
          <div class="ap-actions">
            <el-button type="primary" :loading="approveBusy" data-testid="approve-save" @click="saveApprove">
              保存批注
            </el-button>
            <span class="hint">只写自己那条，别人的只读</span>
          </div>
        </div>
      </div>

      <template #footer>
        <el-button data-testid="approve-close" @click="approveVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 催办弹窗（从详情页搬到主界面）。左：已有催办记录；右/下：写催办 -->
    <el-dialog
      v-model="urgeVisible"
      title="催办"
      width="1000px"
      top="6vh"
      destroy-on-close
      class="urge-dialog"
      data-testid="urge-dialog"
    >
      <div v-loading="urgeLoading" class="urge-body">
        <div class="urge-head-line">
          <span class="urge-title" data-testid="urge-notice-title">{{ urgeNoticeTitle }}</span>
          <span class="hint">仅领导可催办；可重复催办，每次都单独留痕，不改变任何签收状态</span>
        </div>

        <div class="urge-list" data-testid="urge-list">
          <template v-if="urgeRows.length">
            <div v-for="(u, i) in urgeRows" :key="`${u.userId}-${u.createdAt}-${i}`" class="urge-row">
              <span class="urge-who">{{ u.displayName }}</span>
              <span class="urge-time">{{ formatDateTime(u.createdAt) }}</span>
              <span v-if="u.content" class="urge-content">{{ u.content }}</span>
            </div>
          </template>
          <div v-else class="muted urge-empty" data-testid="urge-empty">还没有催办记录</div>
        </div>

        <el-input
          v-model="urgeDraft"
          type="textarea"
          :rows="6"
          class="urge-input"
          maxlength="200"
          show-word-limit
          resize="vertical"
          placeholder="催办说明（可空，最多 200 字）"
          data-testid="urge-input"
        />
        <div class="urge-actions">
          <el-button type="danger" :loading="urgeBusy" data-testid="urge-submit" @click="submitUrge">提交催办</el-button>
        </div>
      </div>

      <template #footer>
        <el-button data-testid="urge-close" @click="urgeVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </AppLayout>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import NotepadPanel from '../components/NotepadPanel.vue'
import RoutineTaskPanel from '../components/RoutineTaskPanel.vue'
import TimeText from '../components/TimeText.vue'
import { noticeApi, diaryApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { useNoticeListStore } from '../stores/noticeList.js'
import { useOfflineStore } from '../stores/offline.js'
import { formatDate, formatDateTime, formatTime, nowClock } from '../utils/time.js'
import { isNodeRed } from '../utils/nodeRed.js'
import { createAdaptivePoller, pollIntervalMs, pollIntervalText } from '../utils/pollSchedule.js'

const TABS = [
  { label: '全部', value: 'all' },
  { label: '今日', value: 'today' },
  { label: '前期', value: 'earlier' },
  // 顺序固定为 全部 | 今日 | 前期 | 经常性工作 | 已完成
  { label: '经常性工作', value: 'routine' },
  { label: '已完成', value: 'done' }
]

const auth = useAuthStore()

/* ————— 右下角悬浮「+ 录入通知」 ————— */
/** fixed 右下 32px（写进内联样式，便于核对计算样式） */
const FAB_STYLE = { position: 'fixed', right: '32px', bottom: '32px' }
/** 有悬浮按钮时列表底部留 72px 内边距，避免遮挡分页条与最后一行 */
const cardBodyStyle = computed(() =>
  auth.canCreateNotice ? 'padding: 16px 12px 72px' : 'padding: 16px 12px 8px'
)
const route = useRoute()
const router = useRouter()
const listStore = useNoticeListStore()

/** 末端无内容填充列的 min-width：吸收剩余宽度，用户把别的列拖窄时右端不会断裂 */
const FILL_MIN = 1

// 列表「观看位置」：初值取自 store —— 从详情/编辑页返回时恢复，F5 后 store 重建即回默认
const tab = ref(listStore.tab)
const workTypes = ref([...listStore.workTypes])
const view = ref(listStore.view)

//：两种视图的正文列宽不同，切换后重新量折叠阈值
watch(view, () => {
  if (view.value === 'full') measureContent()
  else { contentLong.value = {}; contentOpen.value = {} }
})
const sort = ref(listStore.sort)
const order = ref(listStore.order)
const keyword = ref(listStore.keyword)
// 部门级/技术组只看「本单位未受理」的通知（未查看 或 已查看）。
// 非 DEPT 账号不渲染该开关；即便手工传参，后端也会忽略。
const unacceptedOnly = ref(false)
const page = ref(listStore.page)
const size = ref(listStore.size)

const tableWidth = ref(1296)
const items = ref([])
const total = ref(0)
const loading = ref(false)
const silentError = ref('')
const lastUpdated = ref('')
const busyId = ref(null)
const focusId = ref(null)
const tableRef = ref(null)

/* ——— 多选 / 全选 / 批量处理 ———
 * pickedIds 是选择的唯一真源（id 数组）；表格自带的勾选态只是它的镜像，
 * 因此轮询刷新换了行对象后，勾选状态仍然保持一致（不会「已选 N 条」但框是空的）。 */
const pickedIds = ref([])
const crossAll = ref(false) // true = 已「选择全部 N 条」（跨页）
const crossLoading = ref(false)
const batchBusy = ref('') // '' | 'complete' | 'delete' | ...
const BATCH_MAX = 200 // 契约 19.3：单次批量上限 200 条
let selectionSyncLock = false // 程序化改勾选时置位，避免 select/select-all 回写成用户操作
/* 换数据（刷新/轮询/翻页）期间置位：Element Plus 在 data 变化时会清空自身勾选并派发事件，
 * 那不是用户操作，绝不能因此把 pickedIds 清空（否则 30 秒轮询一次就把已选弄丢）。 */
let dataReplacing = false

const selectedCount = computed(() => pickedIds.value.length)
const overBatchLimit = computed(() => selectedCount.value > BATCH_MAX)
const batchDisabled = computed(() => !!batchBusy.value || overBatchLimit.value)

/** 勾选数 == 当前页条数 且 total > 当前页条数 → 出现「选择全部 N 条」 */
const canSelectAllAcrossPages = computed(
  () => !crossAll.value && displayItems.value.length > 0 && selectedCount.value === displayItems.value.length && total.value > displayItems.value.length
)

/** 已选中「含 ≥2 个时间节点」的条数（仅当前页可知，跨页全选时按当前页统计并另行说明） */
const multiNodeCount = computed(() => {
  const set = new Set(pickedIds.value.map(Number))
  return (items.value || []).filter((r) => set.has(Number(r.id)) && Number(r.nodeCount || 0) >= 2).length
})

const BATCH_LABELS = {
  complete: '批量完成',
  uncomplete: '批量撤回完成',
  remind: '批量提醒下级',
  delete: '批量删除',
  accept: '批量受理',
  'unit-complete': '批量完成本单位',
  'unit-uncomplete': '批量撤回本单位完成'
}

/**
 * 轮询间隔按作息动态取值（工作时间 15 秒 / 休息时间 60 秒 / 01:00–07:00 停止）。
 * 每 60 秒一次的「调度检查」会重算间隔并重建数据定时器，所以 11:59 → 12:00 这种跨时段切换
 * 不需要刷新页面。静默期不发请求，但手动「刷新」与切回前台照拉（见 refreshNow / onVisibilityChange）。
 */
const pollText = ref(pollIntervalText(pollIntervalMs(new Date())))
const poller = createAdaptivePoller({
  run: () => {
    if (loading.value) return
    load({ silent: true })
  },
  isPaused: () => document.visibilityState !== 'visible',
  onIntervalChange: (ms) => {
    pollText.value = pollIntervalText(ms)
  }
})
let focusHandled = false

/**
 * 本页所有一次性定时器都登记在这里，卸载时统一 clear。
 * 两个来源：焦点高亮的 3.6 秒复位、恢复滚动位置的逐帧重试。
 */
const pendingTimers = new Set()
function later(fn, ms) {
  const id = setTimeout(() => {
    pendingTimers.delete(id)
    fn()
  }, ms)
  pendingTimers.add(id)
  return id
}
function clearPendingTimers() {
  pendingTimers.forEach((id) => clearTimeout(id))
  pendingTimers.clear()
}

/** highlight=true 的整行置顶（其余保持服务端顺序） */
const displayItems = computed(() => {
  const arr = items.value || []
  const hi = arr.filter((r) => r.highlight)
  if (!hi.length) return arr
  return [...hi, ...arr.filter((r) => !r.highlight)]
})

function workTypeText(t) {
  return t === 'LONG' ? '长期' : t === 'SHORT' ? '短期' : (t || '—')
}

/** 列表行的可见催办条数（缺字段/非数字一律按 0＝不占位） */
function urgedCount(row) {
  const n = Number(row?.urgeCount)
  return Number.isFinite(n) && n > 0 ? n : 0
}

/**
 * 当前查看者（领导）是否已在这条通知上写过批注。
 * 用列表行自带的 annotations 判断——它是按该查看者可见性过滤后的结果，
 * 因此"自己那条"必然在内；isNote 那条是录入人的批注，不算我写的。
 */
function hasMyAnnotation(row) {
  const me = auth.user?.id
  if (me === null || me === undefined) return false
  return (row?.annotations || []).some((a) => !a?.isNote && Number(a.userId) === Number(me))
}

/**
 * 第 55.6 / 57.1 节：列表行的批注＝该行可见的 row.annotations（中心级组取 level=HQ 的行）；
 * note 已由后端合成为其中一条（isNote: true），因此没有单独的「录入人那条」分支。
 * 展示顺序固定 中心级 → 部门级 → 技术组；只返回有内容的组，无批注时返回 []（单元格不占位）。
 * 兜底：字段缺失 / 非数组 / 元素缺字段都不报错。
 */
const ANNOTATION_LEVELS = [
  { level: 'HQ', text: '中心级' },
  { level: 'DEPT', text: '部门级' },
  { level: 'TECH', text: '技术组' }
]

/** 该条批注是不是自己写的（列表在行尾标「（我）」，与详情页一致） */
function isMyAnnotation(a) {
  const me = auth.user?.id
  return me !== null && me !== undefined && Number(a?.userId) === Number(me)
}

/** 一份批注列表 → 按级别分组（列表列与领导批示弹窗共用同一套分组口径） */
function annotationGroupsFrom(list) {
  const groups = ANNOTATION_LEVELS.map((l) => ({ level: l.level, text: l.text, rows: [] }))
  const byLevel = {}
  groups.forEach((g) => {
    byLevel[g.level] = g
  })
  ;(Array.isArray(list) ? list : []).forEach((a) => {
    if (!a || typeof a !== 'object') return
    const content = String(a.content == null ? '' : a.content).trim()
    if (!content) return
    // level=HQ 的行归入中心级组
    const g = byLevel[a.level] || byLevel.DEPT
    const who = String(a.displayName || '').trim()
    g.rows.push({
      // key 带 isNote 后缀：合成的那条与作者自己的批注可能是同一 userId、同一级别
      key: `${g.level}-${a.userId}${a.isNote ? '-note' : ''}`,
      name: who,
      text: `${who ? `${who}：` : ''}${content}`,
      content,
      time: formatDateTime(a.updatedAt || a.createdAt),
      mine: isMyAnnotation(a)
    })
  })
  return groups.filter((g) => g.rows.length)
}

function annotationGroupsOf(row) {
  return annotationGroupsFrom(row?.annotations)
}

/* ————— 领导（GUEST）列表「批示」弹窗（左只读详情 / 右批注区） ————— */
const approveVisible = ref(false)
const approveLoading = ref(false)
const approveBusy = ref(false)
const approveId = ref(null)
const approveDetail = ref(null)
const approveDraft = ref('')
/** 弹窗左栏的时间节点：只读逐行展示，不带任何勾选交互 */
const approveNodes = computed(() => (Array.isArray(approveDetail.value?.nodes) ? approveDetail.value.nodes : []))
const approveGroups = computed(() => annotationGroupsFrom(approveDetail.value?.annotations))

function subTypeText(t) {
  return { FAR_SINGLE: '远期单节点', MULTI: '多节点', NONE: '无节点' }[t] || '—'
}

/** 弹窗输入框回填「自己那条」：领导写的是自己的 annotation 行，note 那条（isNote）不算自己的 */
function myAnnotationContent(d) {
  const me = auth.user?.id
  if (me === null || me === undefined) return ''
  const mine = (Array.isArray(d?.annotations) ? d.annotations : []).find(
    (a) => a && !a.isNote && Number(a.userId) === Number(me)
  )
  return String(mine?.content || '')
}

function openApprove(row) {
  if (!row) return
  approveId.value = row.id
  // 先用列表行占位（标题/正文/节点已在行里），避免打开瞬间空白；随后 detail 覆盖
  approveDetail.value = row
  approveDraft.value = myAnnotationContent(row)
  approveVisible.value = true
  loadApprove()
}

async function loadApprove() {
  if (!approveId.value) return
  approveLoading.value = true
  try {
    const d = await noticeApi.detail(approveId.value)
    approveDetail.value = d
    approveDraft.value = myAnnotationContent(d)
  } catch (e) {
    ElMessage.error(e?.message || '加载通知详情失败')
  } finally {
    approveLoading.value = false
  }
}

async function saveApprove() {
  if (approveBusy.value || !approveId.value) return
  const text = approveDraft.value.trim()
  approveBusy.value = true
  try {
    //：写入口与详情页同一个接口；空内容＝删除自己那条
    const d = await noticeApi.saveAnnotation(approveId.value, text)
    if (d && typeof d === 'object' && Array.isArray(d.annotations)) {
      approveDetail.value = d
      approveDraft.value = myAnnotationContent(d)
    } else {
      await loadApprove()
    }
    ElMessage.success(text ? '批示已保存' : '已删除自己那条批示')
    await load({ silent: true })
  } catch (e) {
    ElMessage.error(e?.message || '批示保存失败')
  } finally {
    approveBusy.value = false
  }
}

/**：主界面勾选节点 —— 按 nodeId 记录在途状态，避免连点重复提交 */
const nodePending = ref({})

/**
 * 主界面直接勾选/取消节点。
 * 节点完成是全局状态（任何人勾选对所有人生效），因此成功后静默重拉一次列表：
 * 节点的 done 会影响后端重算 workType 与单位完成度，只改本地会与后端不一致。
 */
async function toggleNodeInList(row, node) {
  if (!row || !node || auth.isVisitor || nodePending.value[node.id]) return
  const wasDone = !!node.done
  nodePending.value = { ...nodePending.value, [node.id]: true }
  node.done = !wasDone // 乐观更新，给即时反馈
  try {
    if (wasDone) await noticeApi.nodeUndo(row.id, node.id)
    else await noticeApi.nodeDone(row.id, node.id)
    if (!wasDone && rowNodes(row).length >= 2) {
      ElMessage.info('仅完成该节点，整条通知仍未完成')
    }
    load({ silent: true })
  } catch (e) {
    node.done = wasDone // 失败回滚
    ElMessage.error(e?.message || '操作失败')
  } finally {
    const next = { ...nodePending.value }
    delete next[node.id]
    nodePending.value = next
  }
}

/* ————— 详细模式正文折叠：只在「渲染高度 > 半屏」时才出现展开/折叠按钮 ————— */
const contentRefs = new Map()
const contentLong = ref({})
const contentOpen = ref({})

function setContentRef(id, el) {
  if (el) contentRefs.set(id, el)
  else contentRefs.delete(id)
}

/**
 * 量每一行正文的真实渲染高度（内层不设限高，scrollHeight 就是全文高度）。
 * 正文列只有 ~295px 宽，一般通知（一两百字）就有三四百像素高，若按「半屏」判会误伤一大片；
 * 因此这里放宽到「超过一整屏高度」才算长 —— 只折叠真正占上下空间的那些，一般通知不出按钮。
 * 折叠后的显示高度仍是半屏（见 .content-box.long 的 max-height: 50vh）。
 */
async function measureContent() {
  await nextTick()
  const vh = window.innerHeight || 800
  // 超过「七成屏高」就折叠到半屏：既不会误伤普通通知，又能保证折叠后确实省下空间
  const limit = Math.max(520, Math.round(vh * 0.7))
  const next = {}
  contentRefs.forEach((el, id) => {
    if (el && el.scrollHeight > limit) next[id] = true
  })
  contentLong.value = next
}

function toggleListContent(id) {
  contentOpen.value = { ...contentOpen.value, [id]: !contentOpen.value[id] }
}

/** 切到简略模式时清空，回到详细模式重新量 */
function onContentResize() {
  if (view.value === 'full') measureContent()
}

/** 该行要逐行列出的全部节点（后端顺序即显示顺序） */
function rowNodes(row) {
  return Array.isArray(row?.nodes) ? row.nodes : []
}

/* ————— 催办弹窗（主界面入口，从详情页搬过来） ————— */
const urgeVisible = ref(false)
const urgeLoading = ref(false)
const urgeBusy = ref(false)
const urgeId = ref(null)
const urgeNoticeTitle = ref('')
const urgeDraft = ref('')
const urgeRows = ref([])

function openUrge(row) {
  if (!row) return
  urgeId.value = row.id
  urgeNoticeTitle.value = row.title || ''
  urgeDraft.value = ''
  urgeRows.value = []
  urgeVisible.value = true
  loadUrges()
}

async function loadUrges() {
  if (!urgeId.value) return
  urgeLoading.value = true
  try {
    const d = await noticeApi.detail(urgeId.value)
    // 后端已按 createdAt 倒序下发，这里再排一次兜底（新记录永远在最上面）
    urgeRows.value = (Array.isArray(d?.urges) ? d.urges : [])
      .slice()
      .sort((a, b) => String(b?.createdAt || '').localeCompare(String(a?.createdAt || '')))
    if (d?.title) urgeNoticeTitle.value = d.title
  } catch (e) {
    ElMessage.error(e?.message || '加载催办记录失败')
  } finally {
    urgeLoading.value = false
  }
}

/* 说明可空；超 200 字由 maxlength 与后端双保险 */
async function submitUrge() {
  if (urgeBusy.value || !urgeId.value) return
  urgeBusy.value = true
  try {
    await noticeApi.urge(urgeId.value, urgeDraft.value.trim())
    urgeDraft.value = ''
    ElMessage.success('已催办')
    await loadUrges()
    await load({ silent: true })
  } catch (e) {
    ElMessage.error(e?.message || '催办失败')
  } finally {
    urgeBusy.value = false
  }
}


/**
 * 「时间节点」列头三态循环：节点升序 → 节点降序 → 默认（录入时间倒序）。
 * 图标/文案全部由 sortState 派生，保证「显示」与「实际请求参数」永远一致。
 */
const SORT_CYCLE = [
  { sort: 'nodeTime', order: 'asc' },
  { sort: 'nodeTime', order: 'desc' },
  { sort: 'createdAt', order: 'desc' }
]

const sortState = computed(() => {
  if (sort.value === 'nodeTime') return order.value === 'asc' ? 'asc' : 'desc'
  return 'default'
})

const sortHintText = computed(() =>
  sortState.value === 'asc' ? '排序：时间节点 升序' : sortState.value === 'desc' ? '排序：时间节点 降序' : '排序：录入时间 倒序（默认）'
)

const sortHintTitle = computed(
  () =>
    `当前：${sortHintText.value.replace('排序：', '')}；点击列头循环切换 节点升序 → 节点降序 → 录入时间（默认）`
)

/**
 * 列宽全部是**显式 width**（不是 min-width），Element Plus 才会给每一列出拖拽把手。
 * 合计 == 容器宽度 → 默认态 scrollWidth === clientWidth（1366×768 不出横向滚动条）。
 * 用户拖过的列宽（listStore.colOverrides）优先于默认值，且只在本次会话内有效。
 */
const COL_KEY_BY_LABEL = {
  序号: 'seq',
  标题: 'title',
  通知内容: 'content',
  批注: 'note',
  时间节点: 'node',
  录入时间: 'created',
  操作: 'ops'
}

const colW = computed(() => {
  const fallback =
    typeof window !== 'undefined' && window.innerWidth ? window.innerWidth - 110 : 1256
  const avail = Math.max(900, tableWidth.value || fallback)
  let base
  if (view.value === 'full') {
    /*
     * 详细模式（v3 任务 2 的硬约束）：
     *   · 「通知内容」＝全表最宽列，吃掉其余全部宽度，1366 下 ≥40% 表宽；
     *   · 所有列都是显式 width，合计 ≤ 容器宽度，因此 1366×768 不会出现横向滚动条。
     * 固定列取值依据（19px 表头/正文实测）：
     *   序号 66（「序号」两字不竖排）、录入时间 114（日期/时刻两行，16px 日期 91px + 内边距）、
     *   操作 250（88px + 8px + 91px 按钮 + 单元格内边距）、
     *   时间节点 170。
     */
    const SEQ = 66          // 表头「序号」19px(38px) + 24px 内边距 + 余量，不出现省略号
    const CREATED = 114     // 录入时间拆两行（16px 日期 91px + 内边距）
    const OPS = 330         // 领导有三枚按钮（详情/批示/催办）并排，需更宽
    const NODE = 170        // 多节点逐行列出：勾选态 + 19px 日期 106px + 内边距
    /* 最左勾选列 48px。合计仍 == 容器宽度（它进 FIXED 参与折算），
       所以 1366×768 依旧不出横向滚动条。 */
    const SEL = 48          // type="selection" 勾选列
    const FIXED = SEQ + CREATED + OPS + NODE + SEL
    /*
     * v4 修正：原来内容列吃 40%、标题只剩 110px（约 5 字/行、折 3~4 行）、备注只剩 78px
     * （被截成「行驶…」，备注里标红的时间看不见）。现降到 34%，把宽度还给标题与备注；
     * 内容列仍是全表最宽（1366 下 417px，第二宽的「操作」只有 236px）。
     */
    const content = Math.max(320, Math.round(avail * 0.34))
    const title = Math.max(160, Math.round(avail * 0.13))
    const noteWant = avail - FIXED - content - title - 1
    const note = noteWant < 100 ? 100 : noteWant
    const contentFinal = Math.max(320, avail - FIXED - title - note - 1)
    base = { seq: SEQ, title, content: contentFinal, note, node: NODE, created: CREATED, ops: OPS }
  } else {
    // 勾选列 48px 也从可用宽度里扣掉（66 序号 + 150 录入时间 + 330 操作 + 48 勾选）
    const rest = Math.max(430, avail - (66 + 150 + 330 + 48) - 1)
    const title = Math.round(rest * 0.38)
    const note = Math.round(rest * 0.33)
    const node = Math.max(120, rest - title - note)
    base = { seq: 66, title, note, node, created: 150, ops: 330 }
  }
  return { ...base, ...listStore.colOverrides }
})

/** 拖动列头分隔线结束：记住新宽度（仅内存），刷新即回默认 */
function onHeaderDragend(newWidth, oldWidth, column) {
  const key = COL_KEY_BY_LABEL[column && column.label]
  if (!key) return
  listStore.setColWidth(key, newWidth)
}

function truncate(text, n) {
  if (!text) return '（无正文）'
  return text.length > n ? text.slice(0, n) + '…' : text
}

function myUnit(row) {
  if (!Array.isArray(row.units)) return null
  return row.units.find((u) => u.orgId === auth.orgId) || null
}
function myStatus(row) {
  return myUnit(row)?.status || ''
}
function myStatusText(row) {
  return myUnit(row)?.statusText || '无本单位记录'
}
function canAccept(row) {
  return auth.isUnit && ['UNVIEWED', 'VIEWED'].includes(myStatus(row))
}
function canUnitComplete(row) {
  return auth.isUnit && myStatus(row) === 'ACCEPTED'
}

function rowClassName({ row }) {
  const cls = []
  // 置顶行加左侧竖条，与 highlight 的橙色竖条区分（置顶是深蓝）
  if (row.pinned) cls.push('row-pinned')
  if (row.highlight) cls.push('row-highlight')
  if (focusId.value && row.id === focusId.value) cls.push('row-focus')
  return cls.join(' ')
}

/** 列表与跨页全选共用的筛选参数（不含分页） */
function filterParams() {
  return {
    tab: tab.value,
    workTypes: [...workTypes.value],
    view: view.value,
    sort: sort.value,
    order: order.value,
    keyword: keyword.value.trim(),
    // 只在勾选且是部门级/技术组时带上；其它情况为 undefined，compactQuery 会丢弃
    unaccepted: unacceptedOnly.value && auth.isUnit ? 1 : undefined
  }
}

/** 把 pickedIds 回写到表格勾选态（清空后按 id 重新勾上当前页命中的行） */
async function reflectSelection() {
  const t = tableRef.value
  if (!t) return
  await nextTick()
  selectionSyncLock = true
  try {
    t.clearSelection()
    const set = new Set(pickedIds.value.map(Number))
    if (set.size) {
      ;(displayItems.value || []).forEach((row) => {
        if (set.has(Number(row.id))) t.toggleRowSelection(row, true)
      })
    }
  } finally {
    selectionSyncLock = false
  }
}

/** 用户手动勾选/取消单行 → 按 id 集合增删（跨页已选的其它 id 不受影响） */
function onSelect(selection, row) {
  if (selectionSyncLock || dataReplacing) return
  const id = Number(row.id)
  const set = new Set(pickedIds.value.map(Number))
  if ((selection || []).some((r) => Number(r.id) === id)) set.add(id)
  else set.delete(id)
  pickedIds.value = [...set]
  crossAll.value = false
}

/** 用户点表头 checkbox = 当前页全选/全不选 */
function onSelectAll(selection) {
  if (selectionSyncLock || dataReplacing) return
  const rows = selection || []
  if (!rows.length) {
    pickedIds.value = []
    crossAll.value = false
    return
  }
  const set = new Set(pickedIds.value.map(Number))
  ;(displayItems.value || []).forEach((r) => set.add(Number(r.id)))
  pickedIds.value = [...set]
  crossAll.value = false
}

/** 清空已选（切 Tab / 改筛选 / 翻页 / 改排序，以及「取消选择」按钮） */
function clearSelection() {
  const had = pickedIds.value.length > 0
  pickedIds.value = []
  crossAll.value = false
  const t = tableRef.value
  if (t) {
    selectionSyncLock = true
    try {
      t.clearSelection()
    } finally {
      selectionSyncLock = false
    }
  }
  return had
}

/** 跨页全选：拿当前筛选条件下的全部 id（与列表同参数） */
async function selectAllAcrossPages() {
  if (crossLoading.value) return
  crossLoading.value = true
  try {
    const ids = await noticeApi.ids(filterParams())
    if (!Array.isArray(ids) || !ids.length) {
      ElMessage.warning('没取到可选择的 id（当前筛选下可能没有数据），请刷新后重试')
      return
    }
    pickedIds.value = ids.slice()
    crossAll.value = true
    await reflectSelection()
    ElMessage.success(`已选择全部 ${ids.length} 条`)
  } catch (e) {
    const msg = e?.message || '获取全部 id 失败'
    if (e?.status === 404 || /404/.test(msg)) {
      ElMessage.error(`「全选所有页」接口暂不可用（${msg}），可先分页勾选后批量处理`)
    } else {
      ElMessage.error(msg)
    }
  } finally {
    crossLoading.value = false
  }
}

function batchApi(kind, ids) {
  switch (kind) {
    case 'complete':
      return noticeApi.batchComplete(ids)
    case 'uncomplete':
      return noticeApi.batchUncomplete(ids)
    // 未指定单位 = 提醒全部接收单位
    case 'remind':
      return noticeApi.batchRemind(ids)
    case 'delete':
      return noticeApi.batchDelete(ids)
    case 'accept':
      return noticeApi.batchAccept(ids)
    case 'unit-complete':
      return noticeApi.batchUnitComplete(ids)
    case 'unit-uncomplete':
      return noticeApi.batchUnitUncomplete(ids)
    default:
      return Promise.reject(new Error(`未知操作：${kind}`))
  }
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c])
}

/** 部分成功如实提示：成功 X 条，失败 Y 条 + 可折叠的失败原因 */
function showBatchResult(kind, ok, bad) {
  const label = BATCH_LABELS[kind] || '批量操作'
  if (!bad.length) {
    ElMessage.success(`${label}成功 ${ok.length} 条`)
    return
  }
  const items = bad
    .map((f) => `<li><b>#${escapeHtml(f?.id ?? '?')}</b> ${escapeHtml(f?.reason || '未知原因')}</li>`)
    .join('')
  const html = `<div style="font-size:17px;line-height:1.75">
      <div><b>成功 ${ok.length} 条，失败 ${bad.length} 条</b></div>
      <details style="margin-top:8px">
        <summary style="cursor:pointer;color:#1f4e79">展开失败原因（${bad.length} 条）</summary>
        <ul style="margin:8px 0 0 18px;padding:0">${items}</ul>
      </details>
    </div>`
  ElMessageBox.alert(html, `${label}结果`, { dangerouslyUseHTMLString: true, confirmButtonText: '知道了' }).catch(() => {})
  ElMessage.warning(`成功 ${ok.length} 条，失败 ${bad.length} 条`)
}

async function runBatch(kind) {
  if (batchBusy.value) return // 防重复点击
  const ids = pickedIds.value.slice()
  if (!ids.length) {
    ElMessage.warning('请先勾选要处理的通知')
    return
  }
  if (ids.length > BATCH_MAX) {
    ElMessage.warning(`单次最多 ${BATCH_MAX} 条，当前已选 ${ids.length} 条，请分批处理`)
    return
  }

  const label = BATCH_LABELS[kind] || '批量操作'
  if (kind === 'delete') {
    try {
      await ElMessageBox.confirm(
        `确认删除已选的 <b>${ids.length}</b> 条通知？<br/>删除后进入「回收站」（3 天后自动清除），期间可在回收站恢复。`,
        '批量删除确认',
        { confirmButtonText: `删除 ${ids.length} 条`, cancelButtonText: '取消', type: 'warning', dangerouslyUseHTMLString: true }
      )
    } catch (e) {
      return
    }
  } else if (kind === 'complete') {
    const multi = multiNodeCount.value
    const extra = multi > 0 ? `<br/>其中 <b>${multi}</b> 条为含 ≥2 个时间节点的多节点通知，所有节点会一并置为完成。` : ''
    const crossNote = crossAll.value ? '<br/>（跨页全选：多节点统计仅覆盖当前页）' : ''
    try {
      await ElMessageBox.confirm(
        `确认将已选的 <b>${ids.length}</b> 条通知标记为整条已完成？<br/>所有节点置为完成，各单位状态置为已完成。${extra}${crossNote}`,
        '批量完成确认',
        { confirmButtonText: '确认完成', cancelButtonText: '取消', type: 'warning', dangerouslyUseHTMLString: true }
      )
    } catch (e) {
      return
    }
  }

  batchBusy.value = kind
  try {
    const res = await batchApi(kind, ids)
    const ok = Array.isArray(res?.succeeded) ? res.succeeded : []
    const bad = Array.isArray(res?.failed) ? res.failed : []
    // 成功项从选择中移除；失败项留在选择里方便重试
    const drop = new Set(ok.map(Number))
    if (drop.size) pickedIds.value = pickedIds.value.filter((id) => !drop.has(Number(id)))
    if (!pickedIds.value.length) crossAll.value = false
    showBatchResult(kind, ok, bad)
    await load({ silent: true })
    await reflectSelection()
  } catch (e) {
    // code=400（超 200 条 / ids 为空）等：后端 message 原样提示
    const msg = e?.message || `${label}失败`
    if (e?.status === 404 || /404/.test(msg)) {
      ElMessage.error(`${label}接口暂不可用（${msg}），后端可能尚未部署该功能，请稍后重试`)
    } else {
      ElMessage.error(msg)
    }
  } finally {
    batchBusy.value = ''
  }
}

/**：离线可用 —— 点一次把当前账号的数据下载到本机；已启用时点它问是否更新/取消 */
const offline = useOfflineStore()
const offlineReady = ref(false)

async function onOfflineClick() {
  if (offline.saving) return
  if (!offline.enabled) {
    offlineReady.value = true
    const r = await offline.enable()
    if (r.ok) {
      ElMessage.success(`已下载到本机：未完成通知 ${r.meta.unfinished} 条、人员 ${r.meta.persons} 位。断网也能看这些内容。`)
    } else {
      ElMessage.error(r.message || '下载失败')
    }
    return
  }
  try {
    await ElMessageBox.confirm(
      `本机已有 ${offline.savedAt} 的离线数据。要现在更新一份吗？（取消则可以选择清除）`,
      '离线可用',
      { confirmButtonText: '更新', cancelButtonText: '更多', distinguishCancelAndClose: true, type: 'info' }
    )
    const r = await offline.enable()
    if (r.ok) ElMessage.success('离线数据已更新')
    else ElMessage.error(r.message || '更新失败')
  } catch (action) {
    if (action !== 'cancel') return
    try {
      await ElMessageBox.confirm('要清除本机的离线数据吗？清除后断网就打不开内容了。', '清除离线数据', {
        confirmButtonText: '清除',
        cancelButtonText: '保留',
        type: 'warning'
      })
      await offline.disable()
      ElMessage.success('已清除本机离线数据')
    } catch (e) {
      /* 保留：什么都不做 */
    }
  }
}

async function load(opts = {}) {
  // 「经常性工作」Tab 走自己的组件与接口，不请求 /api/notices（避免无谓请求 + 串数据）
  if (tab.value === 'routine') {
    loading.value = false
    return
  }
  const silent = !!opts.silent
  if (!silent) loading.value = true
  try {
    const res = await noticeApi.list({ ...filterParams(), page: page.value, size: size.value })
    dataReplacing = true
    items.value = res?.items || []
    total.value = res?.total || 0
    lastUpdated.value = nowClock()
    silentError.value = ''
    //：联网时刷新列表 → 顺手更新本机离线快照（节流在 store 里，5 分钟内只做一次）
    if (offline.enabled && offline.online) offline.refreshSilently()
    // 轮询刷新会换掉行对象：勾选态按 pickedIds 重新镜像，避免「已选 N 条但框是空的」
    await reflectSelection()
    dataReplacing = false
    await handleFocusQuery()
    if (view.value === 'full') measureContent()
  } catch (e) {
    if (silent) silentError.value = e?.message || '未知错误'
    else ElMessage.error(e?.message || '加载通知列表失败')
  } finally {
    dataReplacing = false
    loading.value = false
  }
}

/** 录入保存后跳回：/notices?focus=<id>，高亮并滚动到该行 */
async function handleFocusQuery() {
  if (focusHandled) return
  const raw = route.query.focus
  if (!raw) return
  const id = Number(raw)
  if (!Number.isFinite(id)) return
  focusHandled = true
  focusId.value = id
  await nextTick()
  const el = document.querySelector('.row-focus')
  if (el && el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'smooth' })
  later(() => {
    focusId.value = null
  }, 3600)
  router.replace({ path: '/notices' })
}

function onFilterChange() {
  clearSelection() // 契约 19.1：改筛选清空已选，防止误操作到看不见的行
  page.value = 1
  scrollToTop()
  // 手动刷新/改筛选：顺手把调度间隔重算一次
  poller.recompute()
  load({ silent: false })
}

/**
 * 「查找」按钮 / 搜索框回车：提交关键词查询。
 * 与「刷新」走同一路径（改筛选本就该重查），单独留个函数名是为了让模板语义清楚，
 * 以后若要给搜索加特殊处理（比如高亮命中词）只改这里。
 */
function onSearch() {
  onFilterChange()
}

function onSizeChange() {
  clearSelection()
  page.value = 1
  scrollToTop()
  load({ silent: false })
}

/** 翻页：v-model 已先改 page，这里只需清空已选再载入 */
function onPageChange() {
  clearSelection()
  scrollToTop()
  load({ silent: false })
}

function changeTab(value) {
  if (tab.value === value) return
  clearSelection()
  tab.value = value
  page.value = 1
  scrollToTop()
  // 同一页面不允许并存多个轮询定时器。
  // 「经常性工作」Tab 不需要通知列表轮询 —— 切进去就停掉，切回来再起。
  if (value === 'routine') stopPolling()
  else startPolling()
  if (value === 'routine') return
  load({ silent: false })
}

function toggleNodeSort() {
  const idx = SORT_CYCLE.findIndex((x) => x.sort === sort.value && x.order === order.value)
  const next = SORT_CYCLE[(idx + 1) % SORT_CYCLE.length]
  clearSelection()
  sort.value = next.sort
  order.value = next.order
  page.value = 1
  scrollToTop()
  load({ silent: false })
}

function goNew() {
  router.push('/notices/new')
}

/* 值班日记导出（仅中心级 HQ）。
 * 走 axios + responseType:'blob'（接口要 Authorization: Bearer，<a href> 直跳带不了 token），
 * 文件名从 Content-Disposition 解析；后端未就绪时只给中文提示，不白屏、不抛未捕获异常。 */
const diaryExporting = ref(false)

/** 从 Content-Disposition 取文件名：优先 filename*=UTF-8''（urlencoded），回退 filename */
function diaryFilenameFrom(disposition, fallback) {
  if (!disposition) return fallback
  const star = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (star && star[1]) {
    try {
      return decodeURIComponent(star[1].trim())
    } catch (e) {
      /* 解码失败则落到下面的普通 filename */
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  if (plain && plain[1]) return plain[1].trim()
  return fallback
}

function diaryStamp(dateStr) {
  // 有选中日期就用它（导出哪一天的文件名就是哪一天），否则退回今天
  const d = dateStr ? new Date(`${dateStr}T00:00:00`) : new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}`
}

/** 触发浏览器下载（blob → createObjectURL → 隐藏 a 点击 → 释放） */
function saveDiaryBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  setTimeout(() => URL.revokeObjectURL(url), 3000)
}

/**
 * 后端业务错误可能被包成 blob（HTTP 200 + {code:403,...}）。
 * 先嗅首字节再读文本：.docx 是 ZIP（魔数 PK），不该把几 MB 二进制当字符串读。
 */
async function diaryEnvelopeFrom(blob) {
  if (!blob || typeof blob.size !== 'number' || !blob.size) return null
  try {
    const head = await blob.slice(0, 1).text()
    if (!/^[\s\[{]/.test(head)) return null
    const body = JSON.parse(await blob.text())
    return body && typeof body === 'object' ? body : null
  } catch (e) {
    return null
  }
}

/** 403/404/网络错误 → 中文文案 */
function diaryExportErrorMessage(e) {
  const status = e?.status
  const code = e?.code
  if (status === 403 || code === 403) return '仅中心级账号可导出值班日记'
  if (status === 404 || code === 404) return '后端未部署值班日记导出接口'
  const raw = String(e?.message || '').trim()
  if (!status && !code) return raw ? `导出失败：${raw}` : '导出失败：网络异常或后端未启动'
  return raw || `导出失败（HTTP ${status}）`
}

async function onExportDiary() {
  if (diaryExporting.value) return // 防重复点击
  diaryExporting.value = true
  try {
    const res = await diaryApi.export()
    if (res?.status === 204) {
      throw Object.assign(new Error('后端未返回文件内容（204 空响应）'), { status: 204 })
    }
    const blob = res?.data
    if (!blob || typeof blob.size !== 'number') throw new Error('后端未返回文件内容')

    // 错误被包成 blob：当场识别并把 message 显示出来，绝不让用户下到一份错误 JSON
    const body = await diaryEnvelopeFrom(blob)
    if (body) {
      if (body.code === 403) throw Object.assign(new Error('仅中心级账号可导出值班日记'), { code: 403 })
      if (body.code === 404) throw Object.assign(new Error('后端未部署值班日记导出接口'), { code: 404 })
      if (body.code !== 0) throw Object.assign(new Error(body.message || '导出失败'), { code: body.code })
      throw new Error('后端返回了 JSON 而不是 Word 文件')
    }
    if (!blob.size) throw new Error('导出文件为空，请稍后重试')

    const headers = res?.headers || {}
    const disposition = headers['content-disposition'] || headers['Content-Disposition'] || ''
    const filename = diaryFilenameFrom(disposition, `值班日记-${diaryStamp()}.docx`)
    saveDiaryBlob(blob, filename)
    ElMessage.success(`已开始下载 ${filename}`)
  } catch (e) {
    ElMessage.error(diaryExportErrorMessage(e))
  } finally {
    diaryExporting.value = false
  }
}

/** 回收站（仅 HQ/ADMIN，路由守卫同样限制） */
function goRecycle() {
  router.push('/recycle')
}
function goDetail(row) {
  // 打开详情后端会删掉本账号的 notice_changed 行；
  // 返回列表时若后端稍后才生效，这里本地也置 false 并记进 store，保证标签立刻消失。
  clearChangedLocally(row)
  router.push(`/notices/${row.id}`)
}

/** 列表行是否显示「有改动」：服务端 hasChanged && 本页没打开过该详情 */
function showChanged(row) {
  return !!row && row.hasChanged === true && !listStore.changedCleared.includes(Number(row.id))
}

function clearChangedLocally(row) {
  if (!row) return
  row.hasChanged = false
  listStore.markChangedCleared(row.id)
}

async function withBusy(row, fn) {
  if (busyId.value) return
  busyId.value = row.id
  try {
    await fn()
    await load({ silent: true })
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busyId.value = null
  }
}

async function doComplete(row) {
  try {
    await ElMessageBox.confirm(
      `确认将「${row.title}」标记为整条已完成？\n（所有节点将置为完成，各单位状态置为已完成）`,
      '整条已完成',
      { confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  /*
   * 多节点通知「整条完成」前再多一道确认，
   * 避免手指一滑把「完成某个节点」误触成「整条全部完成」（nodeCount ≤ 1 保持原交互，不打扰）。
   */
  const nodeCount = Number(row.nodeCount || 0)
  if (nodeCount >= 2) {
    try {
      await ElMessageBox.confirm(
        `该通知含 ${nodeCount} 个时间节点，确认将整条通知标记为已完成？所有节点会一并置为完成。`,
        '多节点确认',
        { confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning' }
      )
    } catch (e) {
      return
    }
  }
  withBusy(row, () => noticeApi.complete(row.id))
}

async function doUncomplete(row) {
  try {
    await ElMessageBox.confirm(`确认撤回「${row.title}」的完成状态？\n（各单位状态回到已受理，节点完成状态不变）`, '撤回完成', {
      confirmButtonText: '确认撤回',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  withBusy(row, () => noticeApi.uncomplete(row.id))
}

function doAccept(row) {
  withBusy(row, async () => {
    await noticeApi.accept(row.id)
    ElMessage.success('已受理')
  })
}

function doUnitComplete(row) {
  withBusy(row, async () => {
    await noticeApi.unitComplete(row.id)
    ElMessage.success('本单位已完成')
  })
}

function doUnitUncomplete(row) {
  withBusy(row, async () => {
    await noticeApi.unitUncomplete(row.id)
    ElMessage.success('已撤回本单位完成')
  })
}

function startPolling() {
  poller.start()
}
function stopPolling() {
  poller.stop()
}
function onVisibilityChange() {
  if (tab.value === 'routine') return
  // 切回前台照拉一次：夜间静默期也允许
  if (document.visibilityState === 'visible') {
    poller.recompute()
    load({ silent: true })
  }
}

let resizeObserver = null

function measureTable() {
  const el = tableRef.value && tableRef.value.$el
  if (el && el.clientWidth) tableWidth.value = el.clientWidth
}

/** 把当前列表状态写回 store（只在内存，供"返回上级"恢复用） */
function persistFilters() {
  listStore.saveFilters({
    tab: tab.value,
    workTypes: [...workTypes.value],
    view: view.value,
    sort: sort.value,
    order: order.value,
    keyword: keyword.value,
    page: page.value,
    size: size.value
  })
}

function currentScrollTop() {
  return window.scrollY || document.documentElement.scrollTop || document.body.scrollTop || 0
}

/** 恢复离开列表时的滚动位置：等数据渲染完（行高确定）再滚，两次兜底防止被截断 */
async function restoreScroll() {
  persistFilters()
  const top = listStore.scrollTop
  if (!top) return
  await nextTick()
  // 数据渲染完成前文档还不够高，scrollTo 会被截断：分几帧重试，直到落到目标位置或文档确实不够长
  for (let i = 0; i < 6; i++) {
    window.scrollTo(0, top)
    if (Math.abs(currentScrollTop() - top) <= 2) break
    await new Promise((resolve) => later(resolve, 80))
  }
}

/** 换 Tab / 筛选 / 排序 / 翻页 → 新视图从头看 */
function scrollToTop() {
  listStore.saveScroll(0)
  window.scrollTo(0, 0)
}

onMounted(async () => {
  // 关掉浏览器自带的滚动恢复，改由 store 精确恢复，避免两边打架
  if ('scrollRestoration' in history) history.scrollRestoration = 'manual'
  // 「经常性工作」Tab 进来时先不启通知轮询（该 Tab 不请求 /api/notices）
  if (tab.value !== 'routine') startPolling()
  document.addEventListener('visibilitychange', onVisibilityChange)
  nextTick(() => {
    measureTable()
    if (typeof ResizeObserver === 'function') {
      resizeObserver = new ResizeObserver(measureTable)
      if (tableRef.value && tableRef.value.$el) resizeObserver.observe(tableRef.value.$el)
    }
  })
  window.addEventListener('resize', measureTable)
  await load({ silent: false })
  await restoreScroll()
})

// 任何筛选条件变化都同步进 store；离开页面前还会再写一次
watch([tab, workTypes, view, sort, order, keyword, page, size], persistFilters, { deep: true })

// 简略/详细切换会改变列数，等 DOM 更新后再量一次宽度；列宽/滚动条要到下一帧才稳定，故再兜一次
watch(view, () => {
  nextTick(measureTable)
  requestAnimationFrame(measureTable)
})

// 从录入页保存回来时（/notices?focus=<id>）重新载入并定位高亮
watch(
  () => route.query.focus,
  (v) => {
    if (!v) return
    focusHandled = false
    // 录入后回到列表要定位新通知；若当前停在「经常性工作」Tab（该 Tab 不请求 /api/notices）先切回全部
    if (tab.value === 'routine') {
      tab.value = 'all'
      startPolling()
    }
    load({ silent: false })
  }
)

onBeforeUnmount(() => {
  // 先记下观看位置，返回时（含浏览器后退）才能回到原处
  persistFilters()
  listStore.saveScroll(currentScrollTop())
  stopPolling()
  clearPendingTimers()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('resize', measureTable)
  if (resizeObserver) resizeObserver.disconnect()
  resizeObserver = null
})
</script>

<style scoped>
/* 列表页：主区（表格）与记事本并排；卡片吃满剩余宽度，记事本宽度由它自己定 */
.page-wrap--list {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}

.page-wrap--list .card {
  flex: 1 1 auto;
  min-width: 0;
}

.card {
  border-radius: 10px;
}

.bar {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid #eef1f5;
}

/* Tab：胶囊样式，选中主色实底白字（11.2） */
.tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.tab {
  padding: 8px 20px;
  border-radius: 999px;
  background: #eef1f5;
  font-size: 19px;
  font-weight: 600;
  color: #4e5969;
  cursor: pointer;
  user-select: none;
  line-height: 1.5;
  transition: background 0.15s ease, color 0.15s ease;
}

.tab:hover {
  background: #e2e8f0;
  color: #1f4e79;
}

.tab.on {
  background: var(--brand);
  color: #fff;
  box-shadow: 0 2px 6px rgba(31, 78, 121, 0.28);
}

.filters {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
  flex-wrap: wrap;
}

/* 长期/短期：分段按钮，视觉与「简略/详细」统一 */
.wt-wrap {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.wt-label {
  font-size: 16px;
  color: #5b6472;
  white-space: nowrap;
}

.wt :deep(.el-checkbox-button__inner) {
  /* 与右侧「简略/详细」完全对齐：19px 字 / 39px 高 / 同圆角 */
  padding: 6px 18px;
  font-size: 19px;
  font-weight: 600;
  line-height: 1.4;
  border-left: 1px solid #dcdfe6;
}

.wt :deep(.el-checkbox-button:first-child .el-checkbox-button__inner) {
  border-left-color: #dcdfe6;
}

/* 选中态用主色实心，和「简略/详细」被选中的样子一致 */
.wt :deep(.el-checkbox-button.is-checked .el-checkbox-button__inner) {
  background: #1f4e79;
  border-color: #1f4e79;
  color: #fff;
  box-shadow: none;
}

.search {
  width: 208px;
}

.status-line {
  padding: 12px 2px 10px;
  font-size: 16px;
  color: #5b6472;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}

.status-line .total {
  font-size: 19px;
  font-weight: 700;
  color: #1f2329;
}

.warn {
  color: #c25e00;
}

/* ——— 批量操作条 ——— */
.batch-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin: 0 0 12px;
  padding: 10px 14px;
  background: #eef4fa;
  border: 1px solid #c8d8e6;
  border-radius: 10px;
}

.batch-count {
  font-size: 19px;
  font-weight: 700;
  color: #1f4e79;
}

.batch-count b {
  color: #d93026;
}

.batch-link {
  font-size: 17px;
  color: #1f4e79;
  text-decoration: underline;
  cursor: pointer;
  user-select: none;
}

.batch-link.disabled {
  color: #a8abb2;
  cursor: not-allowed;
}

.batch-over {
  font-size: 16px;
  color: #c25e00;
  font-weight: 600;
}

/* 勾选列单元格：收窄左右内边距，48px 足够放下 22px 的复选框 */
.notice-table :deep(.col-sel .cell) {
  padding: 0 6px;
}

.title-line {
  font-size: 19px;
  font-weight: 700;
  line-height: 1.6;
  color: #1f2329;
  /* 标题完整换行，不省略、不裁切 */
  white-space: normal;
  word-break: break-word;
}

.tag-line {
  margin-top: 7px;
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

/* 催办小标（沿用 .tag-run 的尺寸与圆角，配色与「有改动」区分开） */
.tag-urge {
  background: #fff4e6;
  color: #b25b00;
  border-color: #ffd8a8;
}

/* 备注完整换行显示，不再截断（简略/详细两种模式一致） */
.note-clamp {
  font-size: 17px;
  line-height: 1.6;
  color: #4e5969;
  white-space: normal;
  word-break: break-word;
}

/* 批注逐行排，段与段之间留一点缝；中心级（原 note）颜色略深以便区分 */
.note-cell .note-clamp + .note-clamp {
  margin-top: 4px;
}

/* 列表批注列的级别组标题（只为有内容的组渲染） */
.an-level {
  font-size: 15px;
  font-weight: 700;
  color: #8a94a6;
  letter-spacing: 0.5px;
}

.note-cell .an-level + .note-clamp {
  margin-top: 2px;
}

.note-cell .an-level:not(:first-child) {
  margin-top: 8px;
}

/* 自己写的那条：与详情页一样淡黄底，便于一眼找到 */
.note-cell .note-clamp.mine {
  background: #fffbe6;
  border-radius: 4px;
}

.note-cell .note-clamp.note-origin {
  color: #1f2329;
}

/* 详细模式备注列被压窄：收窄内边距多挤出 8px；内容仍完整换行（20 节取消 2 行截断） */
.notice-table.is-full .cell-note .cell {
  padding: 0 8px;
}

/* 详细模式标题列被压窄：状态标签在胶囊内折行，不撑破列宽 */
.notice-table.is-full .tag-line > span {
  white-space: normal;
  max-width: 100%;
  word-break: break-word;
  text-align: center;
}

/* 详细模式：时间节点也拆两行（日期 / 时刻） */
.node-two {
  display: inline-flex;
  flex-direction: column;
  line-height: 1.45;
  max-width: 100%;
}

.node-two .nl {
  white-space: nowrap;
}

/* 多节点逐行列出：每个节点「勾选态 + 时间」一行，标签另起一行 */
.nodes {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.node-row {
  display: flex;
  flex-direction: column;
  gap: 1px;
  max-width: 100%;
}

.node-line {
  display: flex;
  align-items: flex-start;
  gap: 4px;
  max-width: 100%;
}

/* 详细模式正文折叠：超过半屏才折叠，折叠态框内滚动（右侧滚动条），底部渐隐 */
.content-box {
  position: relative;
}

.content-box.long:not(.open) {
  max-height: 50vh;
  overflow-y: auto;
  scrollbar-gutter: stable;
  padding-right: 2px;
}

.content-box.long:not(.open)::-webkit-scrollbar {
  width: 9px;
}

.content-box.long:not(.open)::-webkit-scrollbar-thumb {
  background: #c3ccd8;
  border-radius: 6px;
}

.content-box.long:not(.open)::-webkit-scrollbar-track {
  background: #f2f4f7;
  border-radius: 6px;
}

.content-box.long:not(.open)::after {
  content: '';
  position: sticky;
  bottom: 0;
  display: block;
  height: 22px;
  margin-top: -22px;
  background: linear-gradient(180deg, rgba(255, 255, 255, 0), #fff);
  pointer-events: none;
}

.content-actions {
  display: flex;
  justify-content: center;
  margin-top: 4px;
}

.content-actions :deep(.el-button) {
  font-size: 15px;
  font-weight: 600;
}

.node-mark {
  font-size: 17px;
  line-height: 1.6;
  color: #1f4e79;
  flex: none;
}

/* 节点标签：不与时间抢同一行的宽度，长度超出一行也完整换行显示（20 节取消省略） */
.nl-lb {
  padding-left: 24px;
  max-width: 100%;
  font-size: 16px;
  line-height: 1.45;
  color: #4e5969;
  white-space: normal;
  word-break: break-word;
}

/* 已完成的节点：勾选态置绿，和未完成节点区分开 */
.node-mark.done {
  color: #12a150;
}

/*：可点击的节点勾选框 —— 去掉按钮默认外观，保持原方块大小，只加悬浮/禁用反馈 */
.node-mark-btn {
  padding: 0 2px;
  border: none;
  background: transparent;
  font-family: inherit;
  cursor: pointer;
  border-radius: 4px;
  transition: background-color 0.12s ease, color 0.12s ease;
}

.node-mark-btn:hover:not(:disabled) {
  background: #e8f0f8;
  color: #14375a;
}

.node-mark-btn.done:hover:not(:disabled) {
  background: #e6f6ec;
  color: #0d7f3d;
}

.node-mark-btn:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.node-mark-btn.pending {
  opacity: 0.5;
}

.node-mark-btn:focus-visible {
  outline: 2px solid #1f4e79;
  outline-offset: 1px;
}

/* 时间节点列加宽后，标红胶囊收窄左右内边距，保证「☐ + 19px 日期」同行不折断 */
.notice-table .cell-node .node-flag {
  padding: 2px 6px;
}

/* 详细模式列窄：标红胶囊改 17px + 收窄左右内边距，19px 的日期不会被裁 */
.node-flag.node-two {
  font-size: 17px;
  padding: 2px 6px;
  line-height: 1.5;
}

/* 详细模式：录入时间拆两行（日期 / 时刻） */
.created-line {
  font-size: 16px;
  line-height: 1.5;
  color: #4e5969;
  white-space: nowrap;
  word-break: keep-all;
}

.node-meta {
  margin-top: 7px;
  display: flex;
  gap: 6px;
  align-items: center;
  flex-wrap: wrap;
}

.small {
  font-size: 16px;
}

.ops {
  display: flex;
  gap: 8px;
  flex-wrap: nowrap;
  align-items: center;
}

/* Element Plus 给相邻按钮默认 12px 左外边距，改用 flex gap 统一 8px */
.ops :deep(.el-button + .el-button) {
  margin-left: 0;
}

.unit-summary {
  margin-top: 6px;
  font-size: 16px;
  color: #7a8290;
  line-height: 1.7;
}

.pager {
  display: flex;
  justify-content: flex-end;
  padding: 14px 0 10px;
}

/* ————— 右下角固定悬浮「+ 录入通知」 ————— */
.fab-create {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  height: 56px;
  min-width: 56px;
  padding: 0 16px;
  font-family: inherit;
  color: #fff;
  background: var(--brand, #1f4e79);
  border: 1px solid var(--brand-dark, #16395b);
  border-radius: 999px;
  box-shadow: 0 6px 18px rgba(15, 40, 64, 0.28);
  cursor: pointer;
  z-index: 30;
  transition: background-color 0.18s ease, box-shadow 0.18s ease;
}

.fab-create:hover {
  background: var(--brand-dark, #16395b);
  box-shadow: 0 8px 22px rgba(15, 40, 64, 0.36);
}

.fab-plus {
  font-size: 30px;
  font-weight: 400;
  line-height: 1;
}

/* 悬停才展开文字（宽度过渡，不推动布局：fixed 悬浮） */
.fab-label {
  max-width: 0;
  overflow: hidden;
  opacity: 0;
  white-space: nowrap;
  font-size: 17px;
  font-weight: 700;
  transition: max-width 0.18s ease, opacity 0.18s ease, margin-left 0.18s ease;
}

.fab-create:hover .fab-label,
.fab-create:focus-visible .fab-label {
  max-width: 140px;
  opacity: 1;
  margin-left: 6px;
}

/* ——— 领导「批示」弹窗（左详情只读 / 右批注区） ——— */
.approve-body {
  display: flex;
  gap: 20px;
  align-items: flex-start;
}

.approve-left {
  flex: 1 1 56%;
  min-width: 0;
  max-height: 62vh;
  overflow: auto;
  padding-right: 16px;
  border-right: 1px solid #ebeef5;
}

.approve-right {
  flex: 1 1 44%;
  min-width: 0;
  max-height: 70vh;
  display: flex;
  flex-direction: column;
}

/* 批示输入框放大（行数在模板里给到 10 行，这里放大字号/行距） */
.ap-input :deep(.el-textarea__inner) {
  font-size: 17px;
  line-height: 1.9;
  min-height: 360px;
  padding: 14px 16px;
}

/* ————— 催办弹窗 ————— */
.urge-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.urge-head-line {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
}

.urge-title {
  font-size: 19px;
  font-weight: 700;
  color: #1f4e79;
}

.urge-list {
  max-height: 30vh;
  overflow: auto;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  background: #fafbfc;
  padding: 10px 14px;
}

.urge-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 6px 0;
  border-bottom: 1px dashed #eceff3;
  flex-wrap: wrap;
}

.urge-row:last-child {
  border-bottom: none;
}

.urge-who {
  font-size: 16px;
  font-weight: 700;
  color: #1f4e79;
}

.urge-time {
  font-size: 14px;
  color: #8a94a6;
}

.urge-content {
  font-size: 16px;
  color: #303133;
  flex: 1 1 100%;
}

.urge-empty {
  padding: 8px 0;
}

.urge-input :deep(.el-textarea__inner) {
  font-size: 17px;
  line-height: 1.9;
  min-height: 160px;
}

.urge-actions {
  display: flex;
  justify-content: flex-end;
}

.ap-title {
  font-size: 22px;
  font-weight: 700;
  line-height: 1.45;
  color: #1f2329;
  margin-bottom: 8px;
}

.ap-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}

.ap-meta {
  font-size: 15px;
  margin-bottom: 12px;
}

.ap-subtitle {
  font-size: 17px;
  font-weight: 700;
  color: #1f4e79;
  margin: 12px 0 6px;
}

.ap-content {
  font-size: 18px;
  line-height: 1.75;
  color: #1f2329;
}

.ap-nodes {
  border: 1px solid #ebeef5;
  border-radius: 8px;
  background: #fafbfc;
  padding: 6px 12px;
}

.ap-node {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 5px 0;
  font-size: 17px;
  color: #1f2329;
}

/* 只读标记：纯文本符号，不是可点击的勾选框 */
.ap-node-mark {
  color: #8a94a6;
}

.ap-node-mark.done {
  color: #1a7f37;
}

.ap-node-label {
  color: #6b7280;
}

.ap-annotations {
  flex: 1 1 auto;
  min-height: 120px;
  overflow: auto;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  background: #fafbfc;
  padding: 6px 14px;
  margin-bottom: 10px;
}

.ap-level {
  font-size: 15px;
  font-weight: 700;
  color: #8a94a6;
  letter-spacing: 1px;
  padding: 8px 0 4px;
  border-bottom: 1px solid #ebeef5;
}

.ap-ann {
  padding: 8px 0;
  border-bottom: 1px dashed #ebeef5;
}

.ap-ann:last-child {
  border-bottom: none;
}

.ap-ann.mine {
  background: #fffbe6;
  border-radius: 4px;
}

.ap-ann-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.ap-ann-who {
  font-size: 16px;
  font-weight: 700;
  color: #1f4e79;
}

.ap-ann-self {
  font-size: 15px;
  color: #b8860b;
}

.ap-ann-time {
  font-size: 14px;
  color: #8a94a6;
}

.ap-ann-content {
  font-size: 17px;
  line-height: 1.65;
  color: #1f2329;
  white-space: pre-wrap;
  word-break: break-word;
}

.ap-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 10px;
}
</style>