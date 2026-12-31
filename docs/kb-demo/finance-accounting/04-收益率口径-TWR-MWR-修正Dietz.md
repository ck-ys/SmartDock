# 收益率口径：TWR、MWR 与修正 Dietz（示范资料 · 联网取证）

> 标签：示范资料 · 联网取证　|　领域：金融与财务　|　用途：财务与会计分析辅助参考，不构成投资、税务或法律意见。

## 一、三种口径回答不同的问题

- 时间加权收益（TWR）（Time-Weighted Return）：衡量「投资策略 / 基金管理本身」的表现，剔除外部现金流时点的影响：期间按每次外部现金流切成子区间，各子区间收益率几何连乘（或按日估值连乘）。适合评估基金经理或策略，不反映投资者实际拿到多少。
- 资金加权收益（MWR / IRR，Money-Weighted Return）：衡量「投资者这笔钱」的实际回报，受出入金时点与规模影响；内部收益率（IRR / XIRR）是最常用的资金加权收益（MWR / IRR），按现金流日期求解使净现值为 0 的折现率。适合评价个人投资者或项目。
- 修正 Dietz（Modified Dietz）：近似 MWR 的单期方法，不要求逐日估值：R = (期末价值 − 期初价值 − 当期净现金流) ÷ (期初价值 + Σ 现金流 × 权重)，权重按现金流发生在期内的天数占全期比例计算（期初发生权重 1、期末为 0）。适合按月 / 季估算收益，但现金流波动大时误差也大。

## 二、如何选用

1. 评估基金 / 策略 / 投资经理：用 TWR，因为它剥离了申赎影响。
2. 评估投资者账户或一个项目：用 MWR（IRR / XIRR），因为投入的资金时点与金额不同。
3. 只有期初、期末估值与一段现金流且无每日净值：用修正 Dietz 估算单期收益；用现金流修正 Dietz 时要注意大额出入金与期间长度的影响，必要时按日切分。
4. 同一组合 TWR 与 MWR 差异大，通常是进出场时点与市场波动叠加（好行情前后大额入金会抬高 MWR），应说明原因。

## 三、波动拖累（volatility drag）

几何平均收益（复利年化）低于算术平均收益，差约 ≈ σ²/2（波动拖累 / 方差拖累），高波动拖累实际复合增长。例：某组合第一年 +50%、第二年 −50%，算术平均 0%，期末资产只剩 75%（几何平均约 −13.4%）。组合比较要用几何平均或 TWR，不要拿算术平均冒充实际收益；杠杆会放大波动与波动拖累。

## 四、口径核对清单

- 收益是否含分红再投资、是否扣费、税前还是税后；年化方式（复利 vs 简单）、期间是否满一年；收益与风险指标的期间 / 基准 / 频率一致。

## 参考来源

- Investopedia：Modified Dietz Method（https://www.investopedia.com/terms/m/modifieddietzmethod.asp ，检索日期 2026-12-31）
- Portfolio Optimizer：The Mathematics of Portfolio Return（https://portfoliooptimizer.io/ ，检索日期 2026-12-31）
- IBKR：Money Weighted Return and Time Weighted Return（https://www.ibkrguides.com/ ，检索日期 2026-12-31）
- Kitces：Volatility Drag: How Variance Drains Investment Returns（https://www.kitces.com/ ，检索日期 2026-12-31）
- Wikipedia：Modified Dietz method（https://en.wikipedia.org/wiki/Modified_Dietz_method ，检索日期 2026-12-31）
