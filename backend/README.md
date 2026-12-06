# 值班通知系统 · 后端（Spring Boot 4.1.1）

契约依据：`../CONTRACT.md`（第 1~7 节）。包名 `com.example.duty`，端口 **8080**，库 **`duty_db`**。

---

## 1. 环境要求

| 项 | 值 |
|---|---|
| JDK | 21（本项目实测 `/opt/jdk-21+1`） |
| Maven | 3.9.16（`/opt/jdk-21/bin/mvn`） |
| MySQL | 8.4.6，`127.0.0.1:3306`，`root/CHANGE_ME_DB_PASSWORD` |
| 数据库 | `duty_db`（需先建库；表由 JPA `ddl-auto=update` 自动创建） |

`spring-boot-starter-parent` 固定 **4.1.1**，不升不降。

---

## 2. 启动步骤

### 2.1 建库（只需一次）

```bash
C:/mysql/mysql-8.4.6-winx64/bin/mysql.exe -h127.0.0.1 -uroot -pCHANGE_ME_DB_PASSWORD \
  -e "CREATE DATABASE IF NOT EXISTS duty_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
```

### 2.2 编译打包

```bash
export JAVA_HOME=/opt/jdk-21+1
cd backend
/opt/jdk-21/bin/mvn -q -DskipTests package
# 产物：backend/target/duty.jar（可执行 fat jar，含 Tomcat）
```

### 2.3 运行

```bash
cd backend
/opt/jdk-21+1/bin/java.exe -Dfile.encoding=UTF-8 -jar target/duty.jar
```

启动日志出现 `Started DutyApplication` 即成功；随后自动写入组织/账号/AI 配置种子数据（**幂等**，已存在不覆盖）。

### 2.4 重置数据库

```bash
mysql ... -e "DROP DATABASE IF EXISTS duty_db; CREATE DATABASE duty_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
```

重启服务即自动重建 8 张表并重灌种子数据。

### 2.5 托管前端

`pom.xml` 已配置：若 `../frontend/dist` 存在，构建时会被打进 jar 的 `static/`，`java -jar` 后直接访问 `http://127.0.0.1:8080/` 即可。目录不存在时自动跳过，不影响纯后端构建。

> 注意：若前端使用 history 路由，深层链接（如 `/notices/1`）需要回退到 `index.html`；当前后端未实现该回退，前端可改用 hash 路由，或由调度方补一个 fallback 控制器。

---

## 3. 种子账号

组织（`org`）：`id` 按下列顺序生成，一条 SQL 即可核对。

| id | name | level | parent_id |
|---|---|---|---|
| 1 | 中心 | 2（中心） | NULL |
| 2 | 一部 | 3（分队） | 1 |
| 3 | 二部 | 3（分队） | 1 |
| 4 | 技术组 | 3（分队） | 1 |

账号（`sys_user`，密码统一 **`123456`**，BCrypt 存储，`$2a$10$...`）：

| id | username | role | orgId | 说明 |
|---|---|---|---|---|
| 1 | `admin` | ADMIN | NULL | 全权限 |
| 2 | `yuser` | HQ（中心） | 1 | 录入/提醒/完成 |
| 3 | `l1user` | DEPT（一部） | 2 | 只看本单位 |
| 4 | `l2user` | DEPT（二部） | 3 | 只看本单位 |
| 5 | `juser` | DEPT（技术组） | 4 | 只看本单位 |

---

## 4. 接口清单

统一返回 `{code, message, data}`，`code=0` 成功。**HTTP 状态一律 200**，业务结果看 `code`（详见第 6 节说明）。
除 `POST /api/auth/login` 外，全部需要请求头 `Authorization: Bearer <token>`。

### 4.1 认证

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/auth/login` | `{username,password}` → `{token, user:{id,username,displayName,role,orgId,orgName}}` |
| GET | `/api/auth/me` | 当前用户（无 token 返回 `code=401`） |

### 4.2 通知

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/notices/ai-parse` | 登录即可 | `{content}` → `{title,category,nodes,source,raw}` |
| GET | `/api/notices` | 登录 | 列表，见 4.3（含 每行 `annotations[]`、部门级 `unaccepted=1`「只看未受理」） |
| GET | `/api/notices/{id}` | 登录（分队限本单位） | 详情，含 `content`、`units`、`canEdit/canRemind/canComplete` |
| GET | `/api/notices/dashboard` | **仅访客** | 通知态势：`{scope,totals,byStatus,byCategory,byUnit,byWorkType,urgent}`，纯读、无副作用；非访客 `code=403` |
| POST | `/api/notices` | 中心/管理员 | `{title,content,category,note,nodes:[{nodeTime,label}],recipientOrgIds}` |
| PUT | `/api/notices/{id}` | 中心/管理员 | 同上；节点按 `node_time` 对齐，保留已勾选的 `done` 状态 |
| DELETE | `/api/notices/{id}` | 中心/管理员 | 级联删节点与接收行 |
| POST | `/api/notices/{id}/remind` | 中心/管理员 | `{orgIds:[2,3]}`，空/缺省=全部接收单位 |
| POST | `/api/notices/{id}/complete` | 中心/管理员 | 整条完成（R2 级联） |
| POST | `/api/notices/{id}/uncomplete` | 中心/管理员 | 撤回完成 → 全单位回 `ACCEPTED`，节点 `done` 不动 |
| POST | `/api/notices/{id}/accept` | 分队 | 本单位 → `ACCEPTED` |
| POST | `/api/notices/{id}/unit-complete` | 分队 | 本单位 → `DONE` |
| POST | `/api/notices/{id}/unit-uncomplete` | 分队 | 本单位 → `ACCEPTED` |
| POST | `/api/notices/{id}/nodes/{nodeId}/done` | 三级皆可 | 勾节点（**全局生效**） |
| POST | `/api/notices/{id}/nodes/{nodeId}/undo` | 三级皆可 | 取消勾选 |
| POST | `/api/notices/{id}/ack-type-change` | 登录 | 清 `work_type_changed` |
| PUT | `/api/notices/{id}/annotation` | 登录 | **批注**：`{content}` —— 中心/管理员（`HQ`/`ADMIN`）→ 更新 `notice.note`（留空保存＝清空该列，≤2000 截断）；部门/技术组（`DEPT`）与领导（`GUEST`）→ 自己的 `notice_annotation` 行（`level`/`org_id` 写入时快照，一人一条、再写覆盖：`created_at` 不变 `updated_at` 变，留空保存＝删除自己那条）；**只有「非空写入」触发 **（接收单位回 `UNVIEWED` + 挂「有改动」），清空/删除自己那条不触发；可见性：`HQ` 全体可见（含中心级领导写的批注行）、其余仅同单位互见，中心级账号一律落 `note` 故不会重复；返回详情 |
| PUT | `/api/notices/{id}/remark` | 登录 | **旧「写备注」兼容路由**：保留但**内部转调**上面的批注逻辑（落点与空内容语义完全一致），只为防外部脚本断链，前端不再调用；`notice_remark` 不再读写（表保留可查，存量由启动期 `SchemaUpgradeService` 幂等迁入 `notice_annotation`，其中作者为 `ADMIN`/`HQ` 的行按 跳过） |
| POST | `/api/notices/{id}/urge` | **仅领导（GUEST）** | `{content?}` 催办：每次**新增一条**可重复；`content` 可空、超 200 截断；**不改签收状态、不触发「有改动」、不写 `notice_changed`**，只留 `sys_log` 的 `URGE`；返回详情 |
| POST | `/api/notices/purge` | 仅 ADMIN | `{beforeDate:"YYYY-MM-DD"}` 清理，**只删已完成且过期**，返回 `{deleted,skipped}`（见 4.5） |

### 4.3 列表查询参数

```
GET /api/notices?tab=all|today|earlier|done
                &workTypes=LONG,SHORT
                &view=simple|full
                &sort=createdAt|nodeTime&order=asc|desc
                &keyword=&page=1&size=50
                &unaccepted=1
```

`unaccepted`：部门级「只看未受理」= 该通知在**本单位**的接收状态为 `UNVIEWED`/`VIEWED`
（还没点「受理」）；`1`/`true` 开启、缺省关闭；**只对 `DEPT`（部门/技术组）生效**，
`ADMIN`/`HQ`/`GUEST` 传了也忽略（不报错）；与 `tab`/`workTypes`/`keyword` 叠加。
`GET /api/notices/ids`（跨页全选）接受同一组参数，保证「全选」与列表看到的一致。

返回 `data:{total, items:[NoticeListItem], page, size, tab}`。

`NoticeListItem` 字段：`id, seq, title, note, category, workType, workTypeSub, workTypeChanged,
nodes[{id,nodeTime,label,done,doneAt,seq}], activeNodeTime, nodeCount, redFlag, overdue, highlight,
complete, createdAt, completedAt, unitSummary, units[{orgId,orgName,status,statusText,...}]`；
外加 `annotations[]`（该查看者可见的批注 `{userId,orgId,orgName,displayName,level,levelText,content,createdAt,updatedAt}`，
按 `createdAt` 升序、一页一次批量取数）、`remarks`（**恒为空数组**，兼容旧前端）、
`urgeCount`/`lastUrgedAt`、`pinned`、`hasChanged`；
`view=full` 额外带 `content`。

- `seq`：服务端按当前排序从 1 开始、跨页连续（`(page-1)*size + 行号`）。
- `sort=nodeTime`：**SQL 层**按「当前有效节点时间」= `MIN(未完成节点的 node_time)`，全部完成时退化为 `MAX(node_time)`，无节点排最后。
- `keyword`：模糊匹配 `title / note / content`（不含节点标签）。
- 分队排序时被提醒的行置顶（`highlight`），且只出现一次。

### 4.4 管理（均仅 ADMIN，除注明）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET/POST | `/api/users`，`PUT/DELETE /api/users/{id}` | 账号管理；**密码为空表示不改** |
| GET | `/api/orgs` | **所有登录用户可读**（录入页需要选接收单位） |
| POST/PUT/DELETE | `/api/orgs`、`/api/orgs/{id}` | 仅 ADMIN |
| GET/PUT | `/api/ai-config` | 读取/保存 AI 配置（单行） |
| POST | `/api/ai-config/test` | 真实发一次最小请求，回显耗时与模型名 |
| GET | `/api/backups` | 最近 30 条备份记录（`data` 为数组）；可选 `?period=yyyy-MM` 查某月 |
| GET | `/api/backups/status` | 备份状态：`{enabled, intervalSeconds, quietStartHour, quietEndHour, inQuietPeriod, mysqldumpAvailable, mysqldumpPath, detectMessage}`；未探测到 mysqldump 时 `mysqldumpPath` 为 `null`；纯读、无副作用 |
| POST | `/api/backups/run` | 立即刷新滚动快照（顺带刷新当日日份/当月月份） |
| POST | `/api/backups/manual` | 立即手动备份到 `<yyyy-MM>/manual-<ts>.sql.gz`（不覆盖） |
| POST | `/api/backups/yearly` | 立即存年度快照（已存在不覆盖） |
| GET | `/api/backups/months` | 月份聚合（磁盘扫描 + 留存标记，`period` 倒序），见 |
| POST | `/api/backups/months/{period}/retain` | 设置/取消留存保护 `{"retain":true｜false}` |
| DELETE | `/api/backups/months/{period}` | 删除该月文件与记录；`retain=1` 拒绝 |

### 4.5 数据导出（崩溃后手，，仅 ADMIN）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/export/tables` | 可导出表清单 `[{name,label,rows}]` |
| GET | `/api/export/table?name=notice` | 下载单表 CSV |
| GET | `/api/export/all.zip` | 下载 ZIP，内含 8 个 CSV |
| GET | `/api/export/all` | 同上（不带 `.zip` 后缀的别名，见下方说明） |
| POST | `/api/export/ticket` | 签发一次性下载票据（120 秒、用一次即失效） |

- 表名是**写死白名单**（`org / sys_user / notice / notice_node / notice_recipient / ai_config / backup_record / sys_log`），
  非白名单直接 `code=400`，绝不把入参拼进 SQL。
- CSV：UTF-8 **带 BOM**（`EF BB BF`）、`\r\n` 行尾、中文表头；含 `,` `"` 换行的字段加双引号、内部 `"` 转义为 `""`。
- `sys_user.password` 输出固定 `******`，**BCrypt 哈希永不出库**（SQL 里直接用常量，不取该列）。
- `notice.content` 写单元格时换行压成空格（保证一条记录一行，Excel 不会错行）。
- 响应头同时给 `filename="<ascii>"` 与 `filename*=UTF-8''<urlencoded 中文名>`，兼容中文文件名的浏览器。
- ZIP 条目名带 BOM 与中文名（UTF-8 编码），用 Excel/WPS 解压后双击即可打开。
- **下载票据 `?ticket=`**：浏览器原生下载（尤其被 IDM / 迅雷接管时）**带不了 `Authorization` 头**。
  所以导出接口额外接受 `?ticket=<票据>`，票据由 `POST /api/export/ticket`（仅 ADMIN）签发，
  **一次性、120 秒过期、只绑定 userId**；`AuthInterceptor` 只在**没有 Bearer 头**时才走票据分支，
  账号停用校验照常生效。这是导出下载专用的兜底，不是通用鉴权方式。

### 4.6 静态兜底页 `/safety.html`

jar 内 `static/safety.html`，**手写 HTML + 原生 JS，零依赖、不引 CDN**，主界面挂了也能用：

1. 输入管理员账号密码 → 调 `/api/auth/login` 拿 token（存 `sessionStorage`）；
2. 列出 8 张表与行数，每表一个「下载 CSV」，另有「全部下载 ZIP」；
3. 显示最近备份（时间 / 文件名 / 大小 / 状态），数据来自 `/api/backups`；
4. 下载用 `fetch` + `Authorization` 头 + Blob，因为浏览器直接跳转无法带 token；
   一旦检测到被下载管理器接管（响应 204 / 0 字节），自动改走「一次性票据 + 原生导航下载」。
   实测本机 IDM 会拦截 `.zip`/`application/octet-stream` 的 fetch（返回 204 吞掉响应体），
   CSV（`text/csv`）不受影响；票据通道下 IDM 能正常接管并存盘。

基础字号 18px，中文界面。访问 `http://服务器:8080/safety.html`。

### 4.7 清理（purge）口径 —— 覆盖 v1 R7

用户已明确选择「**只删已完成且过期**」，run 1 的「范围内有未完成就整体拒绝 4001」策略已撤销。

- 候选集：`complete=1` 且（最晚节点 `node_time < beforeDate 23:59:59`；无节点用 `created_at`）
- 未完成的通知**既不删除、也不阻断**本次清理，只计入 `skipped`
- 返回体：`{deleted:N, skipped:M, notices:[被删 id], backup:{path,sizeBytes,status}}`
- 删除前**强制**做年度快照；快照失败 → 整体失败（`code=4001`）、报错信息里带原因、**一条都不删**
- 没有候选集时不执行备份、不做删除，`deleted=0`、`message` 说明原因

### 4.8 周工作安排模板

单位共用一套模板，只存「星期几 × 上下午 + 内容 + 人员」，**不绑定具体日期**；套用到某一周时按日期自动对应。
权限沿用周工作安排（`requireTechRoom()`：HQ / DEPT 可用，**ADMIN 403**，领导只读）。
`org_id` **一律取当前登录账号**，不接受请求体传入。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/week-plan-templates/mine` | 本单位模板 `{id, orgId, items:[{id, weekday, period, content, person, sortNo}]}`；单位无模板时**自动建一条空模板**（幂等，`org_id` 唯一约束兜底） |
| POST | `/api/week-plan-templates/items` | body `{weekday, period, content, person?}` → 新增一条，返回该条 |
| PUT | `/api/week-plan-templates/items/{id}` | body 同上（只改传入字段）→ 修改，返回该条；条目不属于本单位模板按 404 |
| DELETE | `/api/week-plan-templates/items/{id}` | 删除一条，返回删除后的模板；归属校验同上 |
| POST | `/api/week-plans/{id}/apply-template` | 把本单位模板套到该周 → `{inserted, skipped, weekId}` |

- `weekday` 1-7（1=周一）；`period` 只能是 `上午` / `下午`（兼容 `AM`/`PM`/`早上`/`中午`，统一归一化）；
  `content` trim 后非空且 ≤500；违规一律 `code=400` + 中文说明。`person` ≤100（超长截断）。
- **套用日期映射**：周一 = `weekStart`，周二 = `weekStart+1` … 周日 = `weekStart+6`。
- **去重**：同一天同一时段内已存在 `content` 完全相同的条目就跳过（计入 `skipped`），所以连点两次第二次 `inserted=0`。
- 插入后刷新该周 `updated_at`，`sort_no` 接着该格（日期 × 时段）现有最大值往后排。

### 4.9 近期事项

中心 / 部门 / 技术组各自梳理的重点事项，用于应对抽查。**与通知完全独立**：条目手工填写，不引用通知、不自动同步；
「近期」**不按时间过滤**，靠 `archived` 手动归档控制列表。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/recent-items` | query `archived=0\|1\|all`（缺省 `0`）、`keyword`、`category`、`progress` → `{items, total}` |
| POST | `/api/recent-items` | body `{title, category?, itemDate?, content?, keyPoints?, progress?}` → 新建 |
| PUT | `/api/recent-items/{id}` | 部分字段更新（只改传入字段） |
| DELETE | `/api/recent-items/{id}` | 物理删除 |
| POST | `/api/recent-items/{id}/archive` | body `{archived: true\|false}` → 归档 / 取消归档 |

元素字段：`{id, title, category, itemDate, progress, progressText, keyPoints, content, archived,
creatorName, createdAt, updatedAt}`；排序 `itemDate` 倒序、同日 `id` 倒序。

- **权限**：`ADMIN` → 403「管理员不使用近期事项」；`GUEST` 只读；`HQ`/`DEPT` 可增删改与归档；
  账号未绑定单位 → 403。**`org_id` 一律取登录态，不接受请求体传入**；跨单位拿别人的 id → **404**（不泄露存在性）。
- **校验**：`title` trim 后非空且 ≤200；`content` ≤2000；`keyPoints` ≤1000；`category` ≤32；
  `progress` 只接受 `PENDING`/`DOING`/`DONE`（`progressText` 依次为 未落实/落实中/已落实）；`itemDate` 缺省当天。
- `keyword` 同时搜 `title` / `content` / `keyPoints`（不区分大小写）。

---

## 5. AI 配置

### 5.1 配置项（`ai_config` 单行 / `PUT /api/ai-config`）

| 字段 | 默认 | 说明 |
|---|---|---|
| `baseUrl` | `http://127.0.0.1:11434` | Ollama 地址；也会自动补 `/v1/chat/completions` |
| `model` | 空 | 如 `qwen3.6:35b` |
| `apiMode` | `openai` | 走 OpenAI 兼容协议 |
| `timeoutSec` | 60 | 模型慢就调大（本机实测 1 秒内返回，建议 120 备用） |
| `enabled` | 0 | 关闭时 `ai-parse` 直接走本地回退（`source=fallback`） |

### 5.2 开启步骤（curl 示例）

```bash
# 1) 管理员登录拿 token
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"123456"}' | python -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")

# 2) 写入配置并启用
curl -s -X PUT http://127.0.0.1:8080/api/ai-config \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"baseUrl":"http://127.0.0.1:11434","model":"qwen3.6:35b","apiMode":"openai","timeoutSec":120,"enabled":true}'

# 3) 连通性测试（真实最小请求）
curl -s -X POST http://127.0.0.1:8080/api/ai-config/test -H "Authorization: Bearer $TOKEN"
```

### 5.3 关思考的关键坑（实测结论）

Ollama 的 `/v1/chat/completions` **会忽略 `think:false`**。qwen3.6 默认开思考，思考 token 会吃光
`max_tokens`，导致 `choices[0].message.content` 为空 → 解析必然失败。

实测四种写法（同一条最小请求，`max_tokens=64`）：

| 写法 | content 长度 | 耗时 | 是否关思考 |
|---|---|---|---|
| `"think": false` | 0 | 1s | ✗ 无效 |
| `"chat_template_kwargs":{"thinking":false}` | 0 | 1s | ✗ |
| `"reasoning_effort":"none"` | 11 | 0s | **✓ 生效** |
| `"think":false,"chat_template_kwargs":{"enable_thinking":false}` | 0 | 1s | ✗ |

因此请求体**同时**发送 `"think": false`（契约第 5 节要求）与 `"reasoning_effort": "none"`（真正生效的开关）。
改完解析耗时从 23 秒（且失败）降到 **1 秒内成功**。

### 5.4 回退规则

AI 未启用 / 未配模型 / 超时 / HTTP 非 2xx / 返回不是可解析 JSON → 全部回退本地正则：
关键词映射分类（军事/政工/后勤/其他）+ `DateParser.parseAll` 抽时间节点 + 首句前 20 字作标题，
`source=fallback`、`raw` 写失败原因。**接口始终返回 200，不会 500。**

---

## 6. 备份

### 6.1 目录与频率

| 类型 | 文件 | 刷新方式 |
|---|---|---|
| 最新 | `backend/backups/rolling.sql.gz`（**永远只有一份**，路径不变） | 每 `app.backup.rolling-interval-seconds`（默认 **3600 秒 = 每小时**，启动后 5 秒先跑一次）由 `.tmp` → `ATOMIC_MOVE` 覆盖 |
| 日份 | `backend/backups/<yyyy-MM>/daily-<yyyy-MM-dd>.sql.gz` | 每小时由 rolling **本地复制**刷新；当天只保留 1 份，次日自动换新文件 |
| 月份 | `backend/backups/<yyyy-MM>/monthly-<yyyy-MM>.sql.gz` | 每小时由 rolling 复制刷新；当月只保留 1 份，跨月后即该月最终状态 |
| 手动 | `backend/backups/<yyyy-MM>/manual-<yyyyMMddHHmmss>.sql.gz` | `POST /api/backups/manual` 每次新增一份，**不覆盖**，永久留存 |
| 年度快照 | `backend/backups/yearly/<yyyy>.sql.gz` | 每年 1 月 1 日 00:05；启动时缺失即补，**已存在不覆盖** |
| 清理前快照 | `backend/backups/yearly/<yyyy>-purge-<yyyyMMddHHmmss>.sql.gz` | 每次 `POST /api/notices/purge` 强制生成，成功后才允许删除 |

- **一次 dump 只产出 rolling**，日份与月份是从 rolling **复制**出来的，绝不重复 `mysqldump`
  （否则每小时三次全库 dump，数据库压力与耗时都是三倍）。
- 所有写入（含复制）一律 `.tmp` → `ATOMIC_MOVE`，任何时刻都不会读到半个文件。
- 夜间静默期沿用 `app.schedule.quiet-start-hour=1` / `quiet-end-hour=7`（含头不含尾 `[01:00, 07:00)`）：
  区间内跳过滚动备份与年度快照检查，07:00 自动恢复，**不新增开关**。
- 目录可用 `app.backup.dir` 覆盖（相对进程工作目录解析）。**在 `backend/` 下启动 jar 才会落在 `backend/backups`。**

实现要点：
- 先写 `rolling.sql.gz.tmp`，成功后 `ATOMIC_MOVE` 原子改名，保证永不会读到半个文件。
- 单线程 `ScheduledExecutorService`；`AtomicBoolean` 守卫，上一次未跑完 → 打 WARN 并**跳过本次**（不排队堆积）。
- `POST /api/backups/run`、`/manual`、`/yearly` 与定时任务**共用同一把 `running` 锁**，占用时返回
  「上一次备份尚未完成」，不排队堆积。
- dump 超过 25 秒记 WARN；单次最长 120 秒，超时由看门狗 `destroyForcibly`。
- **记账口径：一次 dump 一行**。`ROLLING` 的 `file_path` 指向**当日日份**，`MANUAL` 指向手动文件，
  `YEARLY` 指向年度文件；日份/月份之间的复制**不单独记账**。新记录写 `period=yyyy-MM`，旧记录为 `null`（不回填）。

### 6.2 按月留存与删除（ADMIN）

`backup_month` 表由 JPA 自动建：`period varchar(7)` 主键（`yyyy-MM`）、`retain tinyint`（0 可删 / 1 留存保护）、
`updated_at`。**不做任何自动清理**——占用只在界面显示，删不删由人按月决定。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/backups` | 最近 30 条；带 `?period=yyyy-MM` 时返回该月记录（旧记录按 `started_at` 推导） |
| POST | `/api/backups/run` | 刷新 `rolling.sql.gz`，并同步刷新当日日份与当月月份 |
| POST | `/api/backups/manual` | 新增 `manual-<yyyyMMddHHmmss>.sql.gz`（`backup_type=MANUAL`），不覆盖 |
| POST | `/api/backups/yearly` | 年度快照，已存在不覆盖 |
| GET | `/api/backups/months` | `[{period, dailyCount, hasMonthly, manualCount, totalBytes, retain, lastBackupAt}]`，**以磁盘目录扫描为准**、`retain` 取 `backup_month`（无记录视为 0）、按 `period` 倒序 |
| POST | `/api/backups/months/{period}/retain` | body `{"retain": true｜false}`，设置/取消留存 |
| DELETE | `/api/backups/months/{period}` | 删除该月目录全部 `.sql.gz` 与对应 `backup_record` 行；`retain=1` 拒绝并提示「该月已设为留存，请先取消留存」；删当月时 `rolling.sql.gz` 保留不动 |

全部 `/api/backups/**` 仅 ADMIN（`AuthContext.requireAdmin()`）。不做页面内下载/恢复、不做异地备份、不做容量告警。

### 6.3 mysqldump 探测逻辑

按顺序探测，命中即用（启动日志会打印结果）：

1. `app.mysql.bin` 配置的目录下的 `mysqldump.exe`
2. `C:/mysql/mysql-8.4.6-winx64/bin/mysqldump.exe`
3. `C:/mysql/bin/mysqldump.exe`
4. `PATH` 中的 `mysqldump`（用 `mysqldump --version` 试跑验证）

全部失败 → 启动日志 ERROR 并写明已尝试的路径，备份记录写 `FAIL`，业务不受影响。

实际执行的命令：

```
mysqldump --single-transaction --quick --skip-lock-tables \
  -h127.0.0.1 -P3306 -uroot -p****** --default-character-set=utf8mb4 duty_db
  → gzip → backups/rolling.sql.gz.tmp → 原子改名
  → 复制（.tmp → 原子改名）→ backups/<yyyy-MM>/daily-<yyyy-MM-dd>.sql.gz
                              backups/<yyyy-MM>/monthly-<yyyy-MM>.sql.gz
```

> 手动备份是同一套命令，只是直接写 `backups/<yyyy-MM>/manual-<yyyyMMddHHmmss>.sql.gz.tmp` 再原子改名，不经过 rolling。

---

## 7. 实现要点与契约对应

| 契约条目 | 实现位置 |
|---|---|
| 第 1 节 建表/种子 | `entity/*`、`service/SeedService.java`、`application.properties`(`ddl-auto=update`) |
| 第 2 节 权限矩阵 | `common/AuthContext`（require/requireCamp/requireUnit/requireAdmin）+ 各 Controller |
| 第 3 节 R1 四态流转 | `NoticeService.list`（分队自动 `VIEWED` + `highlight` 一次）、`accept`、`unitComplete` |
| 第 3 节 R2 完成级联 | `NoticeService.complete` / `uncomplete` |
| 第 3 节 R3 归类重算 | `NoticeService.classify` / `applyWorkType` / `refreshWorkTypes`，阈值 `app.notice.long-threshold-days` |
| 第 3 节 R4 标红 | `NoticeService.toItem`（`days<=2` 标红，完成不标红） |
| 第 3 节 R5/R6 Tab 与筛选 | `NoticeService.buildWhere` / `buildOrder`（**SQL 层**排序与分页） |
| 第 3 节 R7 清理 | `NoticeService.purge` + `BackupService.snapshotBeforePurge` |
| 第 4 节 时间解析 | `service/DateParser.java` |
| 第 5 节 AI 解析 | `service/AiService.java` |
| 第 7 节 备份 | `service/BackupService.java` |

### 硬约束落实

- **未引 `spring-boot-starter-security`**；鉴权是 `common/AuthInterceptor`（`HandlerInterceptor`）校验 `Authorization: Bearer`。
- 密码哈希只用了 `org.springframework.security:spring-security-crypto` 一个 jar 里的 `BCryptPasswordEncoder`。
- JWT 手写：`javax.crypto.Mac` HMAC-SHA256 + Base64URL，payload 含 `userId/role/orgId/exp`，密钥在 `application.properties` 的 `app.jwt.secret`（**上线请替换**）。
- `notice.content` 为 `LONGTEXT`，无任何长度校验与截断（实测 2244 字写入读回完全一致）。
- `code=0` 为成功；`GlobalExceptionHandler` 兜住所有异常，500 只返回异常类名，不向前端抛栈。

### 需要调度方/前端知晓的两个约定

1. **业务错误一律 HTTP 200**，用 `code` 区分（`401` 未登录、`403` 无权限、`404` 不存在、`409` 状态冲突、`4001` 清理被拒、`500` 内部错误）。前端 axios 应按 `res.data.code` 判断，而不是依赖 HTTP 状态码。
2. `POST /api/notices` 的 `nodes[].nodeTime` 可以是**任意契约第 4 节支持的写法**（`11.20`、`11月20日`、`2026-11-20 09:30` 等），服务端统一用 `DateParser` 归一化为 `yyyy-MM-dd HH:mm:ss`；解析失败返回 400 并给出中文位置提示。

---

## 8. 自测脚本

```bash
cd backend
# 需先启动服务；覆盖交付清单 1-13 项
PYTHONIOENCODING=utf-8 python selftest.py
# 覆盖硬约束补充项（SQL 排序、seq 跨页连续、Tab 口径、筛选、备份）
PYTHONIOENCODING=utf-8 python extra_checks.py
```

两个脚本都会真实建数据、走完整状态流转，**会向 `duty_db` 写入测试通知**；需要干净状态请按 2.4 重置。

### 8.1 样例数据 `seed_demo.py`

```bash
cd backend
PYTHONIOENCODING=utf-8 python seed_demo.py
```

- **可重复执行**：先按标题精确删掉上一批样例（连同节点与接收行），再重新写入；
  不动 `org`/`sys_user`/`ai_config` 种子，也不动用户自己录的通知。
- 生成 **12 条**贴近值班实际的样例（「关于上报冬季值班表的通知」「装备清查情况报送」
  「政治教育材料领取」这类真实口吻，无占位名），覆盖第 13.8 节要求的 8 种形态：
  军事双节点两家已受理一家未查看 / 政工单节点已逾期 / 后勤单节点 2 天内到期 /
  其他无节点 / 已完成 2 条 / 今天录入 3 条 / `remind_flag=1` 1 条 / 距最近节点 >7 天。
- 只用 Python 标准库，通过 MySQL 命令行客户端执行 SQL（SQL 走 stdin，避免 Windows 命令行中文编码问题）；
  mysql 路径可用 `DUTY_MYSQL_BIN` 覆盖，库连接可用 `DUTY_DB_*` 覆盖。
- 跑完把数据**留在库里**，打开主界面即可看效果；脚本会打印校验计数与形态覆盖清单。

### 8.2 离线导出 `tools/export_backup.py`

```bash
# 在项目根目录
PYTHONIOENCODING=utf-8 python tools/export_backup.py backend/backups/rolling.sql.gz -o 导出.xlsx
```

不依赖 MySQL / Spring Boot，流式 gunzip 解析 mysqldump 的 `INSERT INTO`，每表一个 sheet（中文表头）。
用法与限制见 `../tools/README.md`。

---

## 9. 遗留风险

1. `keyword` 只搜 `title/note/content`，不搜时间节点标签（契约未规定范围）。
2. 前端 history 路由的深层链接回退未实现（见 2.5）。
3. `purge` 已按改为「只删已完成且过期」，未完成的只计入 `skipped`；
   注意 `beforeDate` 取得很晚（例如未来日期）时会把**所有**已完成通知都纳入候选，
   前端「清理」按钮建议给出二次确认与影响条数预览。
4. 滚动备份的 dump 与业务共用 MySQL 连接池之外的独立进程，理论上与业务写并发时 `--single-transaction` 保证一致性快照，但重负载下会占用磁盘 IO。
5. 导出接口把整表读进内存再拼 CSV/ZIP；当前数据量（千级）无压力，
   数据量到十万级建议改为流式写出并分页。
6. `tools/export_backup.py` 不还原表结构、不支持 BLOB/视图/存储过程，也不对 `sys_user.password` 脱敏
   （dump 里本来就是哈希）；对外交付的脱敏版本请走 `/api/export/table?name=sys_user`。
7. 下载票据走 URL 查询串（浏览器原生下载无法带头），一次性 + 120 秒过期；
   内网环境下可接受，若日后要上公网应改为 cookie 或短期签名 URL。
8. 装了 IDM / 迅雷下载插件的机器上，`fetch` 取 ZIP 会被插件抢走（返回 204）；
   兜底页已自动切换到票据通道，但用脚本（curl 以外）直接 fetch 该接口时也会遇到同样现象。
