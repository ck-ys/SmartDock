# 临床试验 EDC 数据分级（示范资料 · 联网取证）

> 标签：示范资料 · 联网取证　|　领域：健康与医疗　|　用途：临床试验数据管理参考，不构成临床意见。

## 一、EDC 与数据分级

EDC（Electronic Data Capture，电子数据采集）系统用于采集临床试验病例报告表（CRF / eCRF）数据，内置编辑核查（Edit Check）、必填与范围校验、查询流程与审计追踪。数据分级通常把数据字段按「关键数据」与「非关键数据」划分：

- CRITICAL（关键）：直接决定受试者安全与主要疗效结论的变量，例如入排标准、知情同意、随机化、研究用药暴露、主要疗效终点、严重不良事件（SAE）、生命体征与关键实验室值、肝功能指标等。关键变量要求 100% 核查、源数据核对（SDV）与更严格的双人录入或系统校验。
- 非关键：辅助信息、管理字段等，可降低核查强度。

## 二、Hy's Law 与肝脏安全数据

Hy's Law 是临床试验识别药物性肝损伤（DILI）风险的常用判读规则：排除其他原因后，ALT 或 AST 明显升高（≥3×ULN）同时总胆红素升高（≥2×ULN）且无胆汁淤积表现，提示严重肝损伤风险。FDA 指南指出，试验数据库中 1 例 Hy's Law 病例已令人担忧，2 例则高度提示药物致肝损伤风险。肝功能指标应列为关键数据，设定跨字段核查（ALT/AST 与胆红素联动触发查询）、及时上报并做 eDISH 图分析。

## 三、跨表一致性检查

临床试验中的同一个受试者数据分布在多个表单（CRF）与外部数据源（中心实验室、影像、药房发药记录）中，需要做跨表一致性检查：如入排标准与人口学 / 既往史一致、访视日期与给药日期一致、剂量与暴露时长一致、AE / SAE 起止时间与随访一致、实验室数值与临床判断一致、随机号与分组一致。编辑核查应覆盖：字段缺失、范围校验、逻辑冲突、日期先后、编码表值域、单位换算、重复记录。

## 四、部分日期与 ALCOA+ 原则

某些记录只知道年月或年份（历史病史、既往用药等），形成「部分日期」。部分日期填补原则：按方案 / CRF 填写说明事先约定填补规则（如只填年月则日填默认值或留空并标缺失），补齐后不能伪造精确日期；分析前处理可补齐，原始记录保留原始粒度并标记「部分日期」。试验数据需满足 ALCOA+ 原则：可追溯、清晰、同步、原始、准确，以及完整、一致、持久、可用；所有修改保留审计追踪，不覆盖原值。

## 参考来源

- FDA：Guidance for Industry: Drug-Induced Liver Injury（https://www.fda.gov/media/116737/download ，检索日期 2026-12-31）
- PMC：Emerging Tools to Support DILI Assessment in Clinical Trials（https://pmc.ncbi.nlm.nih.gov/articles/PMC11982145 ，检索日期 2026-12-31）
- SCDM：Edit Check Design Principles（https://scdm.org/wp-content/uploads/2024/05/Edit-Check-Design-Principles.pdf ，检索日期 2026-12-31）
- Quanticate：ALCOA++ Principles for Data Integrity in Clinical Trials（https://www.quanticate.com/blog/alcoa-principles ，检索日期 2026-12-31）
