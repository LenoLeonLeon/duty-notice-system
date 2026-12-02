# Duty Notice System · 值班通知系统

> 把一个组织的「通知下发 → 各单位确认 → 落实跟踪 → 值班统计」搬到一个网页里。
> Spring Boot + Vue 3 · 单机部署 · 无外部依赖服务

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE) [![CI](https://github.com/LenoLeonLeon/duty-notice-system/actions/workflows/ci.yml/badge.svg)](https://github.com/LenoLeonLeon/duty-notice-system/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-orange)]()
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.1-green)]()
[![Vue](https://img.shields.io/badge/Vue-3.5-brightgreen)]()

---

<!-- TOC -->
<details open>
<summary><b>目录</b></summary>

- [这是什么](#这是什么)
- [功能](#功能)
- [技术栈](#技术栈)
- [快速开始](#快速开始)
- [项目结构](#项目结构)
- [设计要点](#设计要点)
- [已知限制](#已知限制)

</details>
<!-- /TOC -->

## 这是什么

一个给中小型组织（几十到几百人、20 个左右客户端）用的**值班通知与落实跟踪系统**。

典型痛点：值班员在群里发通知，谁看了、谁没看、谁落实了，全靠接龙和嘴问。
这个系统把每一条通知变成一条带状态、有时限、可追责、可统计的记录。

### 角色体系（三级）

| 角色 | 代号 | 可见范围 | 能做什么 |
|---|---|---|---|
| **中心级** | `HQ` | 全组织 | 下发通知、看全部状态、导出值班日记、事项记录 |
| **部门级** | `DEPT` | 仅本单位 | 查看/确认发给本单位的通知、填报人员在位、周工作安排 |
| **访客** | `GUEST` | 按归属只读 | 只读，不能改任何状态 |

> 组织默认是「中心 / 一部 / 二部 / 技术组」四层结构，建库时自动写入，可在账号管理里改。

---

## 功能

| 模块 | 说明 |
|---|---|
| **通知管理** | 下发/编辑/删除、多时间节点（一个通知可分阶段截止）、接收单位勾选、长期短期自动分类、逾期标红 |
| **状态跟踪** | 每个接收单位独立状态（未查看 / 已查看 / 已接受 / 已完成），中心级一眼看全 |
| **批量操作** | 批量完成、批量删除（进回收站，3 天可恢复） |
| **值班日记** | 中心级专属，按日期汇总当日通知与落实，导出 Word |
| **周工作安排** | 技术组专属，一周一条，含参会统计 |
| **人员在位** | 部门级填报本单位人员在位状态（在岗/请假/出差/学习），中心级汇总 |
| **事项记录** | 中心级专属的 5 列自填表格（序号/日期/事项/经办人/备注），长期留存 |
| **数据统计** | 值班统计、参会统计，按单位/时间维度 |
| **账号与权限** | 三级角色 + 归属单位绑定，密码 BCrypt |
| **AI 摘要**（可选） | 接入任意 OpenAI 兼容接口，为长通知生成一句话摘要；不配则自动隐藏 |

---

## 技术栈

| 层 | 选型 |
|---|---|
| 后端 | Spring Boot 4.1.1 · Java 21 · Spring Data JPA · MySQL 8 · Apache POI（Word 导出） |
| 前端 | Vue 3.5 · Vite 6 · Element Plus · Pinia · Axios |
| 认证 | 手写 HMAC-SHA256 JWT（12 小时过期） |
| 数据库 | MySQL 8（`ddl-auto=update` 自动建表） |

---

## 快速开始

### 1. 建库

```bash
mysql -h127.0.0.1 -uroot -p < sql/schema.sql
```

### 2. 配置（环境变量优先，均有默认值）

| 变量 | 默认 | 说明 |
|---|---|---|
| `MYSQL_HOST` / `MYSQL_PORT` | `127.0.0.1` / `3306` | 数据库地址 |
| `MYSQL_USER` / `MYSQL_PASSWORD` | `root` / `changeme` | **必须改** |
| `JWT_SECRET` | 占位串 | **必须改成随机 32 字节以上** |

也可以直接改 `backend/src/main/resources/application.properties`。

### 3. 启动后端

```bash
cd backend
mvn -DskipTests package
java -jar target/duty.jar
# 监听 8080；首次启动自动建表并写入 4 个组织、5 个演示账号
```

默认账号（首次启动生成，**上线前请改密码**）：

| 账号 | 角色 | 归属 |
|---|---|---|
| `admin` | 管理员 | — |
| `yuser` | HQ | 中心 |
| `l1user` | DEPT | 一部 |
| `l2user` | DEPT | 二部 |
| `juser` | DEPT | 技术组 |

### 4. 启动前端

```bash
cd frontend
npm install
npm run dev        # http://127.0.0.1:5173
```

生产构建：

```bash
npm run build      # 产物在 dist/，可直接由后端 static 托管
```

---

## 项目结构

```
backend/
  src/main/java/com/example/duty/
    controller/     REST 接口（通知/人员/统计/周安排/导出/账号）
    service/        业务逻辑（权限收口在这一层）
    entity/         JPA 实体
    repo/           数据访问
    common/         鉴权上下文、异常处理、数据范围
  src/main/resources/
    application.properties   配置（环境变量可覆盖）
    static/                  前端构建产物（可选）
frontend/
  src/
    views/          页面（通知列表/详情/编辑/统计/人员/回收站/后台）
    components/     布局、面板、人员表格、提醒
    stores/         Pinia（auth / 通知列表 / 记事本）
    api/            接口封装
    utils/          时间、日期、亮点、轮询
sql/schema.sql      建库脚本
```

---

## 设计要点

1. **权限在服务层收口**：Controller 只做参数校验，数据范围判断集中在 `ScopeService`，避免各接口各写一套漏判。
2. **状态是单位级的**：一条通知 × 每个接收单位 = 一条状态记录，中心级天然看到"谁没确认"。
3. **多时间节点**：一个通知可以带多个截止节点（如"报送截止 / 组织验收"），各自独立标红。
4. **删除可恢复**：软删除进回收站，3 天后自动清理；中心级随时可还原。
5. **导出不阻塞**：值班日记导出走 POI 流式写，20 个客户端规模下无压力。

---

## 已知限制

1. **单机部署**：没有集群/多实例支持，会话是 JWT 无状态但文件导出是本地临时目录。
2. **默认密码**：首次启动会写入演示账号，**部署前必须改**。
3. **AI 摘要是可选功能**：需要自己配 OpenAI 兼容接口，不配则该按钮不出现。
4. **回收站自动清理 3 天**，过期不可恢复。

---

## Star History

[![Star History Chart](https://api.star-history.com/svg?repos=LenoLeonLeon/duty-notice-system&type=Date)](https://star-history.com/#LenoLeonLeon/duty-notice-system&Date)

## 许可证

[MIT](LICENSE)
