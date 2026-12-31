# CMS-HCC 风险调整（示范资料 · 联网取证）

> 标签：示范资料 · 联网取证　|　领域：健康与医疗　|　用途：医疗运营与风险调整计算说明，不构成临床意见。

## 一、CMS-HCC 模型是什么

CMS-HCC（Hierarchical Condition Category，层级条件类别）是 CMS 用于 Medicare Advantage 风险调整的模型：把参保人的诊断、年龄 / 性别等人口学因素映射为风险分（RAF），按预期医疗费用调整支付。目前常用版本是 V28（2024 年模型，约 115 个支付用 HCC）。模型每年发布系数表、映射表（ICD-10-CM 到 HCC）与层级规则，计算前核对版本与人群分段（社区、机构、新参保、双保等）。

## 二、ICD-10 到 HCC 的层级解析

1. ICD-10-CM 诊断码按官方映射表归到某个 HCC（一个码可能对应多个 HCC）。
2. 层级解析（hierarchy）：同一疾病家族内的 HCC 只计最高层级一项。例如糖尿病类别：有急性并发症高于慢性并发症，高于无并发症 / 未特指；同时满足高阶与低阶只计高阶，不同疾病族之间才分别累加。
3. 去重与清理：同一 HCC 重复出现只计一次；部分诊断按清理规则 / 排除列表被排除（如某些症状、无明确诊断含义的码）。
4. 系数叠加：人口学因子 + 各 HCC 系数 + 交互项（如年龄与 HCC 交互）得到原始 RAF；V28 还含部分调整项。

## 三、RAF 计算要点

RAF = 人口学系数 + Σ 各有效 HCC 系数 + 交互项（若模型包含）。核对清单：诊断是否在测量窗口内被记录；是否配 HCC 映射；层级是否只取最高阶；是否重复计分；年龄段系数表是否用对；版本（V22 / V24 / V28）是否统一。V28 相比旧版重划 HCC 类别与系数、增删部分码，会明显改变部分人群的 RAF 分布。

## 四、Rx/Lab 代理与数据来源

- Rx 类模型（RxHCC）：用于 Medicare Part D 处方药保障的风险调整，依据处方药 / 诊断单独建模，与 medical CMS-HCC 不能混算。
- Lab 代理：用实验室检查结果作为诊断或病种的代理信号，用于风险调整研究前要校验代理规则的敏感性与特异性，明确它是分析辅助而非诊断结论。
- 数据来源使用合规的诊疗、理赔与服药记录；风险评估结果用于运营分析。本资料只解释模型结构与计算思路，不诊断疾病或给出确诊结论，模型系数与映射以 CMS 官方文件为准。出现个体健康问题请咨询医生；急症或红旗症状立即就医。

## 参考来源

- CMS：Risk Adjustment Technical Specifications（https://www.cms.gov/ ，检索日期 2026-12-31）
- CMS：Revised CMS-HCC Model Relative Factor Tables（https://www.cms.gov/ ，检索日期 2026-12-31）
- Wolters Kluwer：How CMS-HCC V28 impacts RAF scores（https://www.wolterskluwer.com/ ，检索日期 2026-12-31）
- Solventum：Diabetic HCCs（https://www.solventum.com/ ，检索日期 2026-12-31）
