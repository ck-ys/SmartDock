# SmartDock 架构讲解

本文面向想"读懂这套代码"的开发者：先讲全局分层，再按模块拆解关键决策点。

> **想按代码层级逐层读**：见 [后端架构详解](backend-architecture.md)（构建层级/四层分包/逐域业务接口/智能体全链路，含核心类与方法表）与 [前端架构详解](frontend-architecture.md)（启动链/动态路由与权限/请求层/助手三宿主与 AGUI 事件消费）。本篇保留模块级总览，作为两份详解的索引与交叉对照；冲突时以详解里的 `file:line` 证据为准。
>
> **想要带流程图和清单的网页版**：[后端开发手册](backend-dev-manual.html)（12 章 · 34 张图）与 [前端开发手册](frontend-dev-manual.html)（13 章 · 20 张图），可直接在浏览器打开；图里的文字可选中复制，较宽的图点一下可放大。

## 1. 全局分层

![SmartDock 技术架构](images/architecture.svg)

[这张图看不清？放大查看 →](diagrams.html#architecture)

上图是模块级视图（两条引擎 + 内置 demo + 平台件 + 数据与外部服务）；[README](../README.md)
里的正式系统架构图（`images/architecture-system.png`）把端口、连接类型与组件说明画在一张图上，读代码时以这张为准。

下面是同一套分层在仓库里的落点：

```
┌─ frontend (Vue3 + Element Plus)
│    views/smartdock/{mission,todo,audit,notice,dashboard,profile}   ← 微核心页面族
│    api/smartdock/core/*                                            ← 契约层（与后端端点一一对应）
├─ ruoyi-admin（组合根）
│    web/adapter/*    ← 跨模块端口适配（通知桥/审核探针），依赖方向在此收口
│    com.smartdock.shared.bootstrap  ← 首启建 owner（空库第一个账号，口令走环境变量）
├─ ruoyi-modules
│    ruoyi-mission            微核心（不依赖任何业务模块）
│    ruoyi-profile-engine 画像引擎（只依赖公共件）
│    ruoyi-file-security  文件安全（依赖 ruoyi-system 的端口接口与 ruoyi-risk 上报，不依赖实现）
│    ruoyi-risk / ruoyi-ai-billing / ruoyi-assistant
│    ruoyi-system          平台基座 + 平台转向共享件（模块闸 / 部署形态 / 强制改密）+ 扩展市场
└─ ruoyi-common/*     RuoYi 框架公共件（mybatis/satoken/redis/oss/...）
```

**依赖铁律**：微核心不 import 任何兄弟模块；跨模块协作一律通过
「端口接口定义在消费方、实现落在 admin 组合根（web/adapter）」的单向依赖收口。

## 2. 微核心（ruoyi-mission，包 com.smartdock.mission）

### 2.1 数据模型（三张主表 + 通知）

- `task`：任务头。`status ∈ {DRAFT, COLLECTING, CLOSED}` 三态；
  `assignee_user_ids`（目标成员）、`auditor_user_ids`（审核人）为 JSONB 数组，
  `audit_mode = PUBLISHER`（发布人直审）。
- `task_field`：动态字段定义。`field_type ∈ {text, number, date, select, multi_select, attachment}`，
  select 族带 `options` 数组，`required` 为 0/1。
- `submission`：提交。同一 (task, user) 多行即**多版本**（version 递增），
  `status ∈ {PENDING_AUDIT, APPROVED, REJECTED}`；`data` JSONB 存字段值。
- `notice`：站内通知。`dedup_key` + 部分唯一索引（只对满足条件的行生效的唯一约束；`uk_notice_dedup`）实现幂等投递。

### 2.2 状态机与关键不变量

![内置 demo：任务与提交状态机](images/business-flow.svg)

[这张图看不清？放大查看 →](diagrams.html#business-flow)

下面是同一套状态机的文字版（精确迁移条件以代码为准）：

```
任务: DRAFT ──publish──▶ COLLECTING ──close(需在途提交审毕)──▶ CLOSED
提交: (无) ──submit──▶ PENDING_AUDIT ──approve──▶ APPROVED
                                └──reject──▶ REJECTED ──重提(新版本)──▶ PENDING_AUDIT
```

- 只有 `COLLECTING` 期成员可提交；已有 PENDING_AUDIT/APPROVED 时不可重复提交。
- 退回后重提生成新版本，旧版本只读保留（审计轨迹）。
- `audit` 表只追加（append-only）记录每次决定，`trail` 端点按提交聚合回放。

### 2.3 权限锚（最小集）

| 权限串 | 用途 |
|---|---|
| `smartdock:task:list/add/edit/publish` | 发布人侧 |
| `smartdock:submission:submit` | 成员侧（提交/我的提交）|
| `smartdock:audit:audit` | 审核决定与队列 |
| `smartdock:notice:list` | 站内通知 |

`GET /task/{id}` 返回 `{task, fields, mySubmission}` 三段式，前端详情页一次拿全。

## 3. 画像引擎（ruoyi-profile-engine，包 com.smartdock.profile）

事件源架构三表：`profile_event`（原始事件，按 `source` 分域）→
`profile_score_dimension`/`profile_score_rule`（维度与规则配置）→
`profile_score_snapshot`（评分快照，保留历史）。重算以 `profile_recalc_batch` 批次留痕。

查询端点（锚 `profile:score:query`）：`/profile/subject/page`（主体分页）、
`/profile/score/{source}/{subjectId}`（最新快照 + 历史）、`/profile/dimension/list`。

接入新业务只需两步：向 `profile_event` 写事件（或走 admin 端点的 publish API），
配置维度规则后触发 recalc——不需要改引擎代码。

批 1–4 在此基础上扩出四个子域，仍共用一本事件账本：

| 子域 | 核心表 | 说明 |
|---|---|---|
| 通用协议 | `profile_protocol`、`profile_schema_registry`、`profile_identity_link/merge` | `profile.protocol/v1` 登记；Schema 轻校验；匿名→登录身份归并 |
| 评分模型 | `profile_score_model`、`profile_model_run/snapshot` | 分箱+权重的 JSON 模型；RFM 只是预设；快照链串趋势 |
| 标签分群/复核 | `profile_segment*`、`profile_review_queue`、`profile_engine_config` | 规则/静态名单分群；低分复核抑制重复入队；按源开关自动重算 |
| 分析中心 | `analytics_session/daily/funnel` | 会话化（显式 sessionId 或 30 分钟切分）→ 日汇总 → 趋势/漏斗/留存/自定义 |

分析中心不新增埋点：复用 `profile_event`（单源口径下全部事件写入收口到内置统一源）。
数据进系统只有两条路：内部业务系统走事件协议（`ProfileEventPublisher`），离线数据走 CSV 导入；
两条路都过幂等与 Schema 校验（外部网站采集口已于 2026-10-23 移除）。

## 4. 文件安全（ruoyi-file-security，包 com.smartdock）

OSS 上传事件 → `OssUploadedEventListener` 建单，判定序（顺序不可调换）：

```
⓪ 守卫硬拦（宏/伪装/敏感词命中 → REJECTED）
⓪.5 反馈/助手类目豁免（EXEMPT）
① 总开关
② 管理员豁免
③ 类目需审配置
④ 其余 → PENDING（人工队列）
```

审核决定产生 `FILE_REVIEW_REJECT` 通知（经 admin 的 FileReviewNoticeAdapter 桥接到微核心通知表）。

## 5. 智能体运行时（ruoyi-assistant）

- Agent 按 `agentId` 注册到 AGUI 注册表，统一从 `POST /agui/run/{agentId}` 进入（内置 `smartdock-assistant` 助手应用；该端点由 starter jar 提供，不在本仓源码里）；
- SSE 流式：前端走 `api/smartdock/assistant/aguiClient.ts` 的 `fetch + ReadableStream`（`utils/sse.ts` 是站内通知 EventSource，不是对话流）；
- 工具循环三层：21 个平台工具（`ToolRegistry`）+ 3 个 `BizToolProvider` SPI（mission/profile/analytics，共 14 个业务工具）+ 租户级 MCP；页面上下文随对话框携带；
- 会话状态落 `agentscope` schema（JDBC state store，独立 schema 隔离）；
- 计费：ai-billing 的钱包/积分双轨（`tenant_wallet`、`ai_credit_ledger`）；
  幂等键只覆盖同一订阅内的重复帧，跨订阅或 agent 重建后的重放仍可能重复计费（`BillingModelDecorator` 注释已承认该边界）；
- 包结构：新代码只进 `com.smartdock.assistant.<层>`，四层各放什么——
  controller 只做门卫（权限/参数/返回包装）、service 编排用例、
  domain 放实体（`model/`）与跨层接口（`gateway/`）、infrastructure 放 gateway 实现；
  `com.smartdock.assistant.legacy` 已在批 9（2026-11-21）整树清零，目录不再存在，不要再建 legacy 目录（详见 `backend/AGENTS.md` 门禁节）。

### 5.1 平台转向的共享件与扩展市场（2026-12-14）

平台转向新增的代码没有另开 Maven 模块，按域落在既有三个模块里：

| 包 | 所在模块 | 职责 | 关键类 |
|---|---|---|---|
| `com.smartdock.shared.module` | `ruoyi-system` | 业务模块闸与开关：HTTP 接口按 `@ModuleEndpoint` 归属拦截；后台任务用 `@ModuleEntry` + `ModuleGate`；开关写入口、依赖闭包、审计与恢复点 | `ModuleGateImpl`、`ModuleGateInterceptor`、`ModuleEndpointRegistry`、`ModuleSwitchService`、`ModuleCatalogService` |
| `com.smartdock.shared.deployment` | `ruoyi-system` | 部署形态（`solo` / `shared` / `org`）与 owner：形态切换、回退检查、模块管理身份判据 | `DeploymentService`、`DeploymentModes`、`DeploymentController` |
| `com.smartdock.shared.security` | `ruoyi-system` | 强制改密：标记读取、硬闸拦截、放行清单与异常渲染 | `PwdChangeRequiredInterceptor`、`PwdChangeRequiredPaths`、`PwdChangeFlagService` |
| `com.smartdock.shared.bootstrap` | `ruoyi-admin` | 首启建 owner：`/auth/bootstrap` 状态与创建，口令从配置项 `smartdock.bootstrap.token`（兼容环境变量）读 | `BootstrapController`、`BootstrapService`、`BootstrapTokens` |
| `com.smartdock.market` | `ruoyi-system` | 扩展市场：目录 / 详情 / 安装 / 启停 / 更新 / 卸载 / 来源管理，清单校验与统一响应 | `ExtensionMarketController`、`ExtensionMarketService`、`ExtensionManifestValidator`、`ThemeExtensionHandler` |
| `com.smartdock.assistant.market` | `ruoyi-assistant` | 市场里技能包与连接器两类扩展的落库处理器 | `SkillPackExtensionHandler`、`ConnectorExtensionHandler` |

> 模块闸与开关的判定口径见 [设计取舍](design-decisions.md) 第 26 条；三种部署形态与工作台 / 企业后台分工见第 27 条；首装建 owner 见第 28 条；扩展市场只发清单不带凭据见第 29 条；Solo / Shared 的敏感写接口只认 owner 见第 30 条；专家的审核、冻结快照与权限见第 33 条。
>
> 官方扩展清单的灌种在 `ruoyi-admin` 的 `com.smartdock.market.support.ExtensionCatalogSeeder`，清单文件是 `backend/ruoyi-admin/src/main/resources/market/official-catalog.json`。

## 6. 前端契约层

`frontend/src/api/smartdock/core/` 与后端端点一一对应，是前后端的**单一事实源**：
RuoYi 拦截器对 `R<T>` 信封原样返回、对 `TableDataInfo` 返回裸 `{total, rows}`——
core 层内统一解包，页面只消费业务形状。

## 7. 测试地图

- 微核心状态机/三方鉴权：`ruoyi-mission` 模块测试
- 引擎评分/重算：`ruoyi-profile-engine`
- 适配器桥接（租户穿越/幂等）：`ruoyi-admin/src/test/.../adapter`
- 前端：vitest 122 个测试文件（AGUI 帧解析/助手状态迁移/令牌门禁等；`environment` 仍是 `node`，没有 jsdom 组件挂载测试，也没有 E2E）；用例数以当次 `npm test` 输出为准
