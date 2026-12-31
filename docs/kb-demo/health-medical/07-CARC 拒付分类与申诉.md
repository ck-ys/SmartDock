# CARC 拒付分类与申诉（示范资料 · 联网取证）

> 标签：示范资料 · 联网取证　|　领域：健康与医疗　|　用途：医保结算与拒付流程参考，不构成法律或临床意见。

## 一、CARC 与 RARC 是什么

CARC（Claim Adjustment Reason Codes，理赔调整原因代码）是 X12 标准的外部代码表，在 835 电子赔付通知（ERA）里说明一笔理赔为何少付、拒付或调整，由 X12 代码维护委员会发布更新。RARC（Remittance Advice Remark Codes，赔付说明备注码）用于补充解释：CARC 说明调整大类原因，RARC 补充具体说明（如缺少附件、需要补充资料）。835 的 CAS 段承载调整金额与 CARC 组合，CLP 段给出理赔级别状态与金额。

## 二、拒付分类的常见做法

按处理方向分类，而不是只按代码数字罗列：

1. 可申诉类（如医疗必要性、编码 / 捆绑、重复提交判定、实验性治疗争议）：按政策与合同准备病历、编码依据、医嘱凭证，走对方申诉流程。
2. 需补充资料或更正类（如缺少转诊单、附件、理赔信息不全）：补件、改正后重新提交。
3. 合同或患者责任类（如自付、非保障服务、合同不覆盖）：核对合同条款与患者告知，避免误申诉。
4. 需核对重复 / 协调赔付类：先确认是否已由其他保险支付，再决定退回或调整。

分类之后要记录「代码 + 金额 + 责任环节 + 下一步动作 + 期限」，对高频代码汇总分析（按科室、收费项目、支付方），避免只逐笔处理。

## 三、申诉姿态：OVERTURN / PEND / ADVISE

医保理赔状态常借用 X12 理赔状态类别码里的三个动作词：

- OVERTURN（推翻原决定）：申诉被支持，原拒付或调整被撤销、按协议重新支付。
- PEND（挂起待处理）：需要等待资料或审核，还没有最终决定；此时不能当作终局，需跟踪补件与时限。
- ADVISE（告知）：支付方给出提示性信息，不一定改变理赔决定；根据提示判断是否需要行动，不要误当成拒付处理。

申诉姿态的判断顺序：先确认拒付原因码与合同条款，再判断是否有可提交的新证据，然后选择申诉（目标 OVERTURN）、补充资料后继续等待（PEND）或按提示调整（ADVISE）。每个动作记录日期、联系人、受理编号与回复结果。

## 四、边界

拒付规则与合同条款以实际支付方政策、当地医保部门与所在机构合规部门意见为准。本资料只解释代码分类与处理思路，不构成法律、合规或临床判断；涉及临床必要性的认定应由主管医生与医保办复核。

## 参考来源

- X12：Claim Adjustment Reason Codes（https://x12.org/codes/claim-adjustment-reason-codes ，检索日期 2026-12-31）
- X12：Claim Status Category Codes（https://x12.org/codes/claim-status-category-codes ，检索日期 2026-12-31）
- CMS：Claim Adjustment Reason Code 指南（https://www.cms.gov/regulations-and-guidance/guidance/transmittals/downloads/r2372cp.pdf ，检索日期 2026-12-31）
- Stedi：Claim status codes in plain English（https://www.stedi.com/blog/claim-status-codes-in-plain-english ，检索日期 2026-12-31）
