# 贡献指南

感谢关注 SmartDock。本文件面向外部贡献者；仓库内的 AI 代理工作规则见 [AGENTS.md](AGENTS.md)。

## 先开 Issue

- 提 bug / 功能建议前，先在 Issues 里搜索是否已有同题；没有就按模板开一个。
- 大改动（新模块、接口或表结构变更、依赖升级）先开 Issue 讨论，确认方向后再写代码，避免白做。
- 小的错字、失效链接修复可以直接提 PR，不必先开 Issue。

## 开发流程

1. Fork 本仓库，从最新 `master` 切出分支，命名 `<type>/<简短主题>`：
   - type 取 `feat`、`fix`、`docs`、`chore`、`test`、`refactor`、`perf`、`ci`
   - 例：`fix/analytics-funnel-empty`、`docs/deploy-redis-prefix`
2. 只改本任务涉及的文件；不要顺手重构无关代码，不要把多个不相关需求混进一个 PR。
3. 提交信息用 Conventional Commits：`<type>(<scope>): <人话主题>`。
4. 本地验证（至少跑与改动相关的）：
   - 后端单测：`cd backend && mvn test -DskipTests=false -P local`
   - 前端单测与构建：`cd frontend && npm test && npm run build:prod`
   - 涉及界面/交互：附改前、改后截图；涉及统计：写清口径和数字
5. 向 `master` 提 PR，按模板填写。
6. 合并后删除分支（本地和远端都删），不留长期分支。

## PR 检查单

- [ ] 提交信息符合 Conventional Commits
- [ ] 只含本任务文件（没有 `git add -A` / `git add .`）
- [ ] 后端编译 + 单测通过；前端 `npm test` 与 `npm run build:prod` 通过
- [ ] 界面改动附改前/改后截图；统计改动附口径
- [ ] 表结构变更同时更新 `backend/script/sql/baseline/` 与 `migration/`
- [ ] 日志、截图、配置示例已脱敏（无密钥、内网地址、真实人名/公司名）
- [ ] 没有提交构建产物、依赖目录、密钥文件
- [ ] 主要由 AI 生成的代码，已逐行看过并在 PR 描述里说明

## 数据与密钥

- 不要把真实密钥、令牌、内网地址、生产数据写进代码、SQL、种子或文档示例。
- 演示数据请用仓库自带的种子脚本生成，不要提交真实用户数据。

## 许可

本项目使用 [Apache License 2.0](LICENSE)。提交 PR 即表示你同意以该许可授权你的贡献。
