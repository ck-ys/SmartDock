# 货币时间价值：月供、NPV 与 IRR（示范资料 · 联网取证）

> 标签：示范资料 · 联网取证　|　领域：金融与财务　|　用途：财务与会计分析辅助参考，不构成投资、税务或法律意见。

## 一、普通年金现值与贷款月供

普通年金现值公式：PV = PMT × [1 − (1 + i)^(−n)] ÷ i，PMT 为每期等额支付，i 为每期利率，n 为期数。贷款月供是已知本金 PV、月利率 i（年利率 ÷ 12）和期数 n，反求 PMT = PV × i ÷ [1 − (1 + i)^(−n)]。注意口径一致：年利率按月计息要用月利率与月数，先付年金与普通年金差一期贴现。摊还表每期拆成「利息 = 期初本金 × i」「本金 = 月供 − 利息」，逐期滚到期末余额为 0。

## 二、净现值（NPV）

NPV = Σ CFt ÷ (1 + r)^t − 初始投资（CFt 为第 t 期净现金流，r 为折现率）。决策规则：单一项目 NPV > 0 通常可接受；互斥项目选 NPV 更大者。折现率应与现金流风险匹配，名义现金流配名义折现率，税后现金流用税后折现率；不要把融资现金流混进项目现金流（否则重复计算）。NPV 的优点是考虑资金时间价值与全部现金流，缺点是对折现率与现金流预测敏感。

## 三、IRR 与符号多次变化

IRR 是让 NPV 等于 0 的折现率，适合快速比较，但有三个常见陷阱：

1. 符号多次变化：现金流正负交替（如建设期投、运营期收、期末大修再投）时，NPV 方程可能有多个实数解，IRR 不唯一，不能直接使用。可改用 NPV 或 MIRR（修正内部收益率）——把正现金流按再投资率复利到期末、负现金流按融资率折现到期初，得到唯一解。
2. 互斥项目规模差异：小项目 IRR 高但绝对财富增量小，应与 NPV 决策一致优先看 NPV。
3. 再投资假设：IRR 隐含各期现金流按 IRR 再投资，现实中可能达不到；MIRR 明确再投资率以缓解这个问题。

## 四、互斥项目与差异现金流

当 IRR 与 NPV 结论冲突时，做增量现金流（B − A）的 NPV 或比较两个项目寿命周期内的等价年金（EAA）。同时核对折现率、期限、残值与营运资金回收是否一致；如有通胀，统一用名义或实际口径，不要混用。所有测算都应标注假设并做敏感性分析。

## 参考来源

- Farhat Lectures：Present Value of an Ordinary Annuity: Formula + Example（https://farhatlectures.com/present-value-of-an-ordinary-annuity ，检索日期 2026-12-31）
- UEN Pressbooks：Annuities and Loan Amortization（https://uen.pressbooks.pub/finance4150/chapter/tvm-annuities ，检索日期 2026-12-31）
- APERS：IRR Formula, MIRR & the Reinvestment Assumption（https://apers.app/learn/financial-modeling/returns-analysis/irr-time-value-reinvestment-assumption ，检索日期 2026-12-31）
- McKinsey：Internal rate of return: A cautionary tale（https://www.mckinsey.com/capabilities/strategy-and-corporate-finance/our-insights/internal-rate-of-return-a-cautionary-tale ，检索日期 2026-12-31）
