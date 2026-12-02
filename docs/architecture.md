# Architecture · duty-notice-system

## 分层

```
┌──────────────────────────────────────────────┐
│  Vue 3 前端（Element Plus + Pinia）           │
│  views/ 页面 · components/ 组件 · stores/ 状态 │
└───────────────────────┬──────────────────────┘
                        │ /api/*（JWT Bearer）
┌───────────────────────▼──────────────────────┐
│  Controller 层：参数校验 + 响应包装             │
└───────────────────────┬──────────────────────┘
┌───────────────────────▼──────────────────────┐
│  Service 层：业务规则 + 权限收口                 │
│  └─ ScopeService：HQ/DEPT/GUEST 数据范围        │
└───────────────────────┬──────────────────────┘
┌───────────────────────▼──────────────────────┐
│  Repository 层：Spring Data JPA               │
└───────────────────────┬──────────────────────┘
                        ▼
                   MySQL 8 (duty_db)
```

## 权限模型

三个角色 + 归属单位：

| 角色 | 读范围 | 写范围 |
|---|---|---|
| `HQ`（中心级） | 全部单位 | 通知/人员/统计/导出全部 |
| `DEPT`（部门级） | 仅本单位 | 本单位状态、在位填报、周安排 |
| `GUEST`（访客） | 按归属单位只读 | 无 |

**关键约定**：数据范围判断只在 `ScopeService` 一处，Controller 不做 scope 判断。
新增接口时只需调用 `scopeService.readOrgId(user)`（null = 不限）。

## 核心数据模型

```
Notice（通知）
 ├─ NoticeNode（时间节点，1:N）      多截止点各自标红
 ├─ NoticeRecipient（接收单位，1:N）
 │    └─ 状态：UNVIEWED / VIEWED / ACCEPTED / DONE
 ├─ NoticeRemark（备注）
 └─ NoticeReminder（到点提醒，按账号）

Org（组织树：中心 → 部门）
SysUser（账号：username / role / org_id）
Person / PersonStatus / PersonExtra（人员与在位）
WeekPlan / WeekPlanItem（周安排）
ItemRecord（事项记录，HQ 专属）
AttendPerson / AttendRecord（参会统计，技术组）
```

## 前端结构

| 目录 | 内容 |
|---|---|
| `views/` | 页面（通知列表/详情/编辑、统计、人员、回收站、后台） |
| `components/` | 布局、记事本、提醒轮询、人员表格、列设置 |
| `stores/` | auth（角色与可见性）、noticeList、notepad |
| `api/` | 接口封装 + `mock.js`（无后端时的假数据） |
| `utils/` | 时间、日期解析、节点标红、轮询 |

## 关键设计决策

1. **状态是单位级的**：Notice × Recipient = 一条状态，天然支持"谁没确认"。
2. **多时间节点**：一个通知可带多个截止点，各自独立计算逾期与标红。
3. **软删除 + 回收站**：3 天可恢复，由定时任务清理。
4. **导出走 POI 流式写**：20 客户端规模下不阻塞请求线程。
5. **mock 模式**：`VITE_USE_MOCK=true` 时前端完全脱离后端运行，便于演示与截图。

## 部署形态

单机：MySQL 8 + `java -jar duty.jar`（内置 Tomcat）+ 静态资源（`npm run build` 后放
`backend/src/main/resources/static/`）。无 Redis、无消息队列、无外部服务。
