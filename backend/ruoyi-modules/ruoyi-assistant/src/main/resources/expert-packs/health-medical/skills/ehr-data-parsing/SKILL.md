---
name: ehr-data-parsing
description: "解析 HL7v2 消息与 FHIR R4 资源，抽取临床字段并做数据质量检查"
version: "1.1.0"
displayName: 电子病历数据解析
minRole: member
license: MIT-0
---
> **免责声明与禁止项（健康与医疗）**：本内容仅作健康信息理解、医学文献阅读或医疗运营流程辅助参考，**不诊断、不开药、不替代医生**（不诊断疾病、不开具处方或用药方案、不替代医生面诊与急诊处理）；不提供确诊结论、不推荐或调整药物剂量。出现胸痛、呼吸困难、意识改变、严重出血、持续高热、孕产/儿童急症等急症或红旗症状，请立即就医或拨打当地急救电话。

# 电子病历数据解析

从 HL7v2 管道分隔消息与 FHIR R4 JSON 资源中抽取患者人口学、检验结果、诊断与用药信息，并完成格式转换与数据质量检查。

## 适用场景

- 拿到 HL7v2 批次文件（ORU 检验结果、ADT 入院/更新、ORM 医嘱），需要抽取为表格。
- 拿到 FHIR R4 的 Patient、Observation、Condition、MedicationRequest 或 Bundle，需要展平为分析表。
- 需要把 HL7v2 段映射到 FHIR 资源，或核对抽取字段与编码系统。
- 对 EHR 导出数据做完整性、日期合法性、编码成员与重复检查。

不覆盖：HL7v3/CDA、FHIR 服务器部署、SMART on FHIR 认证、实时消息路由。

## 第一步：确认输入格式与消息类型

- **HL7v2**：管道分隔、段式结构，每段以 3 字符标识开头（`MSH|PID|OBX...`）。先看消息类型：
  - `ORU^R01`（检验结果）→ 抽取 OBR + OBX；`ADT^A01/A08`（入院/更新）→ 抽取 PID + PV1；`ORM^O01`（医嘱）→ 抽取 ORC + OBR；`MDM^T02` 文档通知。
- **FHIR R4**：JSON 资源。单资源按资源类型读取；Bundle 遍历 `entry[]`，按 `resourceType` 过滤，并跟随 `link` 中 `relation: next` 翻页直到结束。

## 第二步：HL7v2 段与字段

关键段与内容：

| 段 | 名称 | 包含 |
|---|---|---|
| MSH | 消息头 | 发送/接收应用、消息类型、时间戳、版本 |
| PID | 患者标识 | MRN、姓名、出生日期、性别、地址、电话 |
| PV1 | 就诊 | 就诊号、患者类别、主治医生 |
| OBR | 观察申请 | 申请号、检验项目、开单提供者 |
| OBX | 观察结果 | 结果值、单位、参考范围、异常标记 |
| DG1 | 诊断 | 诊断编码、类型、描述 |
| AL1 | 过敏 | 过敏原、反应、严重度 |

PID 常用字段：

| 字段 | 位置 | 格式 |
|---|---|---|
| Patient ID | PID-3 | CX：`ID^^^authority^type` |
| Patient Name | PID-5 | XPN：`Family^Given^Middle` |
| Date of Birth | PID-7 | `YYYYMMDD` |
| Sex | PID-8 | M / F / O / U |
| Address | PID-11 | XAD：`Street^City^State^Zip` |
| Phone | PID-13 | XTN |

OBX 常用字段：OBX-2 值类型（NM 数值 / ST 字符串 / CE 编码）、OBX-3 检验编码与名称、OBX-5 结果值、OBX-6 单位、OBX-7 参考范围、OBX-8 异常标记（N 正常、H 高、L 低、A 异常）、OBX-11 状态（F 最终、P 初步、C 修正）。

解析步骤（无解析库时人工按此执行）：

1. 统一段分隔符为回车 `\r`（很多文件是 `\r\n` 或 `\n`，按 `\n` 直接切会破坏段）。
2. 按段拆分消息，逐段读取标识；访问子字段前先确认该段非空、字段存在，避免越界或读到错位值。
3. 需要多条消息时，按消息头（`MSH|` 起始）切分批次文件，并保留每条消息的患者标识与申请号。
4. 读取 OBX-5 前先看 OBX-2：数值与编码的解析逻辑不同，不能混读。
5. 不要把所有 OBX 都当化验：结合 OBR 上下文与 OBX-3 编码系统区分检验、生命体征、影像印象与备注。

有 HL7 解析库时可由用户自行使用；没有时按上述字段表逐段读取，并在输出中标注「人工解析、可能遗漏可选字段」。

## 第三步：FHIR R4 资源抽取

- **Patient**：标识（按 system URI 匹配 MRN）、姓名（family/given）、性别、出生日期、地址。
- **Observation**：状态、code 中 system 为 LOINC 官方 URI（loinc.org）的编码与 display、值（注意 `valueQuantity` 与 `valueCodeableConcept` 等可选类型）、`effectiveDateTime`（或 `effectivePeriod` 等变体）、subject 引用。
- **Condition**：临床状态、编码列表分别按系统取 SNOMED CT（`snomed.info/sct`）与 ICD-10（`icd-10`），不要取 `coding[0]` 假设顺序；记录 onset。
- **MedicationRequest**：状态、药品编码（如 RxNorm）、剂量说明文本、开单时间、患者引用。
- **Bundle 展平**：按 `resourceType` 过滤 Observation 等资源，逐条抽取成行；检查分页链接，不能只取第一页。
- 所有编码都按 system URI 提取，不依赖数组位置；日期可能只有年或年月（如 `2024`、`2024-01`），要按可变精度解析。

## 第四步：HL7v2 → FHIR 概念映射

| HL7v2 段 | FHIR 资源 | 关键字段 |
|---|---|---|
| PID | Patient | identifier、name、birthDate、gender |
| PV1 | Encounter | class、period、participant |
| OBR + OBX | Observation | code、value、effectiveDateTime、status |
| DG1 | Condition | code、onsetDateTime、clinicalStatus |
| ORC + RXE | MedicationRequest | medicationCodeableConcept、dosageInstruction |
| AL1 | AllergyIntolerance | code、reaction、criticality |

## 第五步：数据质量检查

| 检查 | 通过 | 警告 | 失败 |
|---|---|---|---|
| 必填字段完整性 | ≥95% | 80–95% | <80% |
| 日期可解析性 | 0 个解析错误 | — | 任意解析错误 |
| 日期范围 | 均在合理范围 | — | 未来日期或早于 1900 |
| 编码系统成员 | 全部有效 | — | 任意未识别编码 |
| 重复患者 ID | 0 个完全重复 | — | 同一 MRN 人口学信息冲突 |

检查步骤：

1. **完整性**：逐必填列计算非空比例；列缺失直接记失败。
2. **日期合法性**：HL7v2 日期按 `YYYYMMDD[HHmmss]` 解析，FHIR 日期允许可变精度；无日期值跳过，解析失败或超范围逐条列出（索引、原值、原因）。
3. **编码成员**：核对 `system` 字段与期望 URI 一致（如 LOINC 必须是 loinc.org 对应 URI），无 system 的编码视为歧义；列出不在有效集合内的编码。
4. **状态过滤**：分析数据集只用最终状态（如 Observation `status: final`），排除 preliminary，避免被后续修正的结果混入。
5. **重复与冲突**：同一 MRN 多条人口学记录比对姓名、生日、性别；冲突需人工核实。

## 常见错误

- 假设 HL7v2 所有版本字段位置固定，不检查空段或缺失字段。
- 按 `\n` 而非 `\r` 切分 HL7v2 段。
- 不看 OBX-2 值类型直接读 OBX-5。
- 把所有 OBX 当化验结果。
- 硬编码 FHIR 字段路径，不看 choice type 变体。
- 把 preliminary 结果纳入分析。
- 按 `coding[0]` 取编码，不按 system URI 取。
- 只处理 FHIR Bundle 第一页。
- 把 HL7v2 日期与 FHIR 日期都当同一种格式解析。
- 接受没有 system URI 的编码。

## 输出格式

1. **结论与输入确认**：数据格式、消息/资源类型、抽取范围（2–3 句）。
2. **字段映射表**：目标字段 ← 源段/字段或 FHIR 路径，注明编码系统与单位。
3. **解析步骤/伪代码**：关键处理规则（分段、过滤、翻页、状态过滤、单位处理）。
4. **质量检查报告**：各项指标、失败清单（行号/患者标识/原因）、重复与冲突。
5. **待人工核实**：缺失字段、歧义编码、缺失 system 的条目。

## 检查清单

- [ ] 已确认 HL7v2 消息类型或 FHIR 资源类型。
- [ ] 段分隔符已统一，空段/缺失字段已处理。
- [ ] OBX 已按 OBX-2 区分类型，并按 OBR/编码系统过滤非化验观察。
- [ ] 编码按 system URI 提取，日期按各自格式解析。
- [ ] 仅使用 final 状态的结果。
- [ ] Bundle 已检查分页。
- [ ] 已完成完整性、日期、编码与重复检查并列出失败项。
- [ ] 未编造字段值或未记录的映射。

## 边界与不做

- 不提供临床诊断或治疗建议；解析结果仅用于数据流程与质控辅助。
- 不部署 FHIR 服务器、不处理认证、不做实时消息路由。
- 不访问或输出与任务无关的患者身份信息；示例中尽量使用去标识化数据。
- 无法解析或字段缺失时明确说明，不猜测填值。

## 免责声明与禁止项

> **免责声明**：本内容仅作健康科普、医学文献辅助与医疗运营流程参考，不构成诊断或治疗意见；**不诊断、不开药、不替代医生**，不提供用药处方。出现急症或红旗症状请立即就医或拨打急救电话。

- **禁止项 1**：不诊断疾病或给出确诊结论。
- **禁止项 2**：不开具处方、剂量或用药方案。
- **禁止项 3**：不替代医生面诊与急诊处理；急症或红旗症状立即就医。
- **禁止项 4**：不编造或篡改临床数据；涉及患者隐私须最小化使用并遵循机构合规要求。
