## 关联 Issue
Closes #

## 改了什么 / 为什么
<!-- 现状问题 → 改动 → 结果行为；一段话说清，不写流水账 -->

## 怎么验证的（只写真跑过的）
- [ ] 后端：`cd backend && mvn test -DskipTests=false -P local`
- [ ] 前端：`cd frontend && npm test && npm run build:prod`
- [ ] 活体：账号 → 页面 → 步骤 → 预期结果
- [ ] 界面改动：附改前 / 改后截图
- [ ] 统计改动：附口径与数字

## 类型与影响面
- [ ] feat [ ] fix [ ] docs [ ] refactor [ ] perf [ ] chore
- 影响：前端 / 后端 / 数据库 / 配置 / 助手 / 画像 / 分析
- 破坏性变更：无 / 有（说明迁移方式）

## 检查单
- [ ] 提交信息符合 Conventional Commits
- [ ] 只含本任务文件（没有 `git add -A`）
- [ ] 无密钥 / 内网地址 / 真实人名（日志与截图已脱敏）
- [ ] 表结构变更已同步 baseline + migration
- [ ] 主要由 AI 生成的代码已逐行看过，并在描述中说明
