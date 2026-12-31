# HL7v2 与 FHIR R4 常用字段（示范资料 · 联网取证）

> 标签：示范资料 · 联网取证　|　领域：健康与医疗　|　用途：医疗数据解析与接口对接参考，不构成临床意见。

## 一、HL7v2 消息的基本结构

HL7v2 以段（Segment）为行、以字段（Field）和组件（Component）用竖线和脱字符分隔。常见段：MSH（消息头，含消息类型、发送方）、PID（患者标识）、PV1（就诊信息）、ORC/OBR（医嘱 / 检验申请）、OBX（检验结果）、AL1（过敏史）。OBX 中 OBX-1 为序号、OBX-2 为值类型、OBX-3 为观察标识、OBX-4 为子标识、OBX-5 为观察值、OBX-6 为单位、OBX-7 为参考范围、OBX-8 为异常标志、OBX-14 为观察时间。解析前先确认消息版本（如 2.5.1）与字符集（MSH-18）。

## 二、OBX-2 决定值类型

OBX-2 是解析 OBX-5 的关键：常见取值有 NM（数值，如检验结果）、ST（字符串）、TX（文本）、CE / CWE（编码值，通常含编码、文字和一个编码系统标识）、ED（嵌入数据）、DT / TS（日期时间）等。忽略 OBX-2 直接按字符串取值，会把编码值和量纲单位读错；出现 CWE 时通常需要展开「编码 + 编码系统 + 显示文字」三部分，并保留原始编码系统。

## 三、FHIR R4 常用资源与编码

FHIR R4 用资源（Resource）表达：Patient（患者）、Observation（检验 / 体征观察）、Condition（诊断）、Encounter（就诊）、DiagnosticReport（诊断报告）、MedicationRequest（用药医嘱）。常用数据类型：code / Coding / CodeableConcept（编码值的三种形态），Reference（引用其他资源），Identifier（业务标识）。CodeableConcept 里的 Coding 带 system（编码体系 URI）与 code；常见 system URI 包括 LOINC（http://loinc.org）、SNOMED CT（http://snomed.info/sct）、ICD-10-CM（http://hl7.org/fhir/sid/icd-10-cm）、UCUM（http://unitsofmeasure.org，单位）。映射时注意 FHIR 的必填字段与扩展（extension），不要丢掉原始编码和单位。

## 四、v2 到 FHIR 的对照与注意事项

HL7 官方提供 v2-to-FHIR 映射指南：一种 v2 段或消息类型对应一个或多个 FHIR 资源；OBX 通常映射为 Observation，多个 OBX 可组成 DiagnosticReport。数据质量检查应覆盖：必填字段缺失、值域不在标准表、时间格式、单位缺失、编码无 system、同一患者标识（PID-3 vs Patient.identifier）不一致。遇到无法映射的编码，保留原始值并标记待人工核对，不臆造编码含义。

## 参考来源

- HL7 FHIR R4 Datatypes Mappings（http://hl7.org/fhir/R4/datatypes-mappings.html ，检索日期 2026-12-31）
- HL7 Version 2 to FHIR Implementation Guide（https://build.fhir.org/ig/HL7/v2-to-fhir/ ，检索日期 2026-12-31）
- HL7 v2-to-FHIR OBX 映射表（https://github.com/HL7/v2-to-fhir ，检索日期 2026-12-31）
