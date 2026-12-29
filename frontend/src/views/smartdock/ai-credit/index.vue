<template>
  <div class="dcs-ops-page credit-page">
    <OperationsPageHeader
      title="积分套餐"
      eyebrow="AI 配置与用量"
      subtitle="两层账本：套餐积分先用，用完是否扣钱包余额由「余额兜底」开关决定——不开就停，不会偷偷扣现金。"
      :metrics="headerMetrics"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="reloadAll">刷新</el-button>
      </template>
    </OperationsPageHeader>

    <!-- 区1（Q2=案1）：余额 Hero —— 一屏回答「这周还能用多少」；细节收进下方折叠区 -->
    <el-card shadow="never" class="dcs-ops-table-card status-card">
      <template #header>
        <div class="card-head">
          <span>本周额度</span>
          <span class="head-sub">扣减顺序：套餐周池 → 加油包 → 钱包余额（需开启余额兜底）</span>
        </div>
      </template>

      <!-- Q2：主角 —— 剩余积分 + 约多少轮对话；不订阅时说明现在扣的是钱包 -->
      <div class="credit-hero">
        <div class="credit-hero__main">
          <span class="credit-hero__label">{{ summary.subscribed ? '本周还能用' : '本周可用额度' }}</span>
          <strong class="credit-hero__value">{{ fmt(weeklyLeft) }}</strong>
          <span class="credit-hero__unit">积分<span v-if="weeklyLeft > 0" class="credit-hero__approx"> · 约 {{ fmt(roundsOf(weeklyLeft)) }} 轮对话</span></span>
          <span class="credit-hero__hint">
            {{ summary.subscribed ? `下次恢复 ${nextWeekStartText}（从订阅开始每 7 天）；本周已用 ${fmt(summary.weeklyUsed)}` : '当前按钱包余额计费，积分池不动；订阅套餐后对话先扣套餐积分' }}
          </span>
        </div>
        <div class="credit-hero__side">
          <div class="credit-hero__cell">
            <span class="credit-hero__cell-label">当前档位</span>
            <span class="credit-hero__cell-value">
              <span v-if="summary.subscribed" class="ui-pill ui-pill--pos">{{ summary.planName }}</span>
              <span v-else class="ui-pill ui-pill--muted">未订阅</span>
            </span>
            <span class="credit-hero__cell-hint">{{ summary.subscribed ? `至 ${shortDate(summary.endTime)}` : '下方选一个档位开始' }}</span>
          </div>
          <div class="credit-hero__cell">
            <span class="credit-hero__cell-label">加油包余额</span>
            <span class="credit-hero__cell-value">{{ fmt(summary.tankBalance) }}</span>
            <span class="credit-hero__cell-hint">一次性，不受周池限制</span>
          </div>
        </div>
      </div>

      <!-- Q8：术语收进「技术参数」——窗口/整周期/滚动规则放这里，需要时展开 -->
      <el-collapse v-model="techOpen" class="credit-tech">
        <el-collapse-item name="tech">
          <template #title>
            <span class="credit-tech__title">技术参数（5 小时窗口、整周期总额、扣减顺序）</span>
          </template>
          <div class="credit-tech__body">
            <div class="credit-tech__row">
              <span class="credit-tech__k">{{ summary.windowHours }} 小时窗口</span>
              <span class="credit-tech__v">剩余 {{ fmt(windowLeft) }} / {{ fmt(summary.windowCap) }} 积分</span>
            </div>
            <p class="credit-tech__note">滚动窗口只限周池扣减：{{ summary.windowHours }} 小时内用超 {{ fmt(summary.windowCap) }} 积分会短暂受限，超出部分自动走加油包。</p>
            <template v-if="summary.subscribed && summary.totalQuota > 0">
              <div class="credit-tech__row">
                <span class="credit-tech__k">整周期总额</span>
                <span class="credit-tech__v">剩余 {{ fmt(totalRemaining) }} / {{ fmt(summary.totalQuota) }} 积分</span>
              </div>
              <p class="credit-tech__note">本订阅期已用 {{ fmt(summary.termUsed) }} 积分（{{ totalUsedPct }}%）· 暂不限制，按周池节奏走。</p>
            </template>
            <div class="credit-tech__row">
              <span class="credit-tech__k">扣减顺序</span>
              <span class="credit-tech__v">周池 → 加油包 → 余额（需开启兜底）</span>
            </div>
          </div>
        </el-collapse-item>
      </el-collapse>

      <!-- 没订阅时积分池不动=预期，显式说真话并指路钱包流水 -->
      <el-alert
        v-if="!summary.subscribed"
        class="wallet-lead"
        type="info"
        :closable="false"
        show-icon
        title="当前按钱包余额计费：助手对话的扣费记录在「钱包流水」页，本页积分池不会变动；订阅套餐后对话会先扣套餐积分"
      />
    </el-card>

    <!-- 区1：档位（业务批8 Q4：description 上卡 + 中间档高亮 + 技术参数收灰字 + 加油包升格窄卡） -->
    <el-card shadow="never" class="dcs-ops-table-card" v-loading="loading">
      <template #header>
        <div class="card-head"><span>订阅档位</span><span class="head-sub">订阅后立即生效；切换档位旧订阅即停（剩余周池不结转）</span></div>
      </template>
      <el-row :gutter="16">
        <el-col v-for="(p, idx) in subscribePlans" :key="p.planCode" :xs="24" :sm="12" :md="8">
          <div
            class="plan-card"
            :class="{ current: summary.planCode === p.planCode, hot: p.planCode === recommendedPlanCode, off: p.enabled === '0' }"
          >
            <span v-if="p.planCode === recommendedPlanCode" class="ui-pill ui-pill--warn plan-hot-badge">最受欢迎</span>
            <span v-if="p.enabled === '0'" class="ui-pill ui-pill--muted plan-off-tag">已下架 · 仅超管可见</span>
            <div class="plan-name" :class="`plan-name-${idx}`">{{ p.planName }}</div>
            <div class="plan-price">
              ¥{{ Number(p.priceYuan).toFixed(0) }}<span class="plan-per"> / {{ p.durationWeeks }} 周</span>
            </div>
            <!-- 业务反馈批1015b Q12：整周期总额上卡（此前只有"每周"，看不出整期一共多少） -->
            <div class="plan-total">整周期总额 {{ fmt(planTotal(p)) }} 积分</div>
            <!-- 业务批8 Q4：库里的「适合谁」人话副标语上卡（此前 0 处渲染） -->
            <div v-if="p.description" class="plan-who">{{ p.description }}</div>
            <ul class="plan-features">
              <!-- step5 P2-D5 回修：轮数按经济档（×2）折算，重模型轮数腰斩以上——不标注会被当承诺 -->
              <li>
                每周 {{ fmt(p.weeklyCredits) }} 积分 ≈ {{ fmt(roundsPerWeek(p)) }} 轮对话<span class="rounds-basis"
                  >（按经济档模型折算，重模型更少）</span
                >
              </li>
              <li v-if="p.websearchLimitPerUserDaily > 0">每日联网搜索 {{ fmt(p.websearchLimitPerUserDaily) }} 次</li>
              <!-- 额度三级管控批 Q18=1：这是企业没自己设上限时的最后一级兜底（Q4=3 第三环）。
                   与下面企业页的三个档位按钮不是同一个数：那三个按周池÷人数现算，这个只是预填/兜底 -->
              <li v-if="(p.suggestedDailyCreditPerUser ?? 0) > 0">
                每人每日建议 {{ fmt(p.suggestedDailyCreditPerUser!) }} 积分<span class="rounds-basis"
                  >（企业没自己设时按这个数）</span
                >
              </li>
              <li>对话 / 工具 / 联网全场景可用</li>
            </ul>
            <!-- 业务批8 Q4：防刷窗口是风控参数，不当主卖点，收卡底一行灰字 -->
            <div class="plan-tech">突发用量保护：{{ p.windowHours }} 小时窗口上限 {{ fmt(p.windowCredits) }} 积分</div>
            <div class="plan-actions">
              <el-button
                v-if="showCommercial"
                v-hasPermi="['smartdock:aicredit:subscribe']"
                class="plan-buy"
                :type="summary.planCode === p.planCode ? 'success' : 'primary'"
                :plain="summary.planCode !== p.planCode && p.planCode !== recommendedPlanCode"
                :disabled="p.enabled === '0'"
                :loading="busy === p.planCode"
                @click="onSubscribe(p)"
              >
                {{
                  p.enabled === '0'
                    ? '已下架'
                    : summary.planCode === p.planCode
                      ? '续订 / 重新起算'
                      : `订阅 · 扣钱包 ¥${Number(p.priceYuan).toFixed(0)}`
                }}
              </el-button>
              <!-- 计费批 Q13=1：已订阅时，更高档可升配（按剩余周期补差价，不退款）；更低档到期后再选 -->
              <el-button
                v-if="canUpgrade(p) && showCommercial"
                v-hasPermi="['smartdock:aicredit:subscribe']"
                size="small"
                text
                type="warning"
                :loading="busy === 'up:' + p.planCode"
                @click="onUpgrade(p)"
                >升配到本档</el-button
              >
              <!-- 业务批8 Q4：赠送开通（不扣钱包，仅超管）与改价入口 -->
              <el-button v-hasPermi="['smartdock:aicredit:plan-edit']" size="small" text type="primary" @click="onSubscribe(p, true)">赠送</el-button>
              <el-button v-hasPermi="['smartdock:aicredit:plan-edit']" size="small" text @click="openPlanEdit(p)">改价</el-button>
            </div>
            <span v-if="summary.planCode === p.planCode" class="ui-pill ui-pill--pos plan-cur">当前档</span>
            <!-- 业务批8 Q4：改价影响提示——该档当前在订租户数（跨租户，仅超管可见数据） -->
            <div v-if="planActiveCounts[p.planCode] > 0" class="plan-active-n">
              当前 {{ planActiveCounts[p.planCode] }} 家租户在订此档，改价立即影响它们
            </div>
          </div>
        </el-col>
      </el-row>
      <!-- 业务批8 Q4：加油包升格——从「当前状态」小按钮升为卡区横条窄卡（此前藏在余额盒里难发现） -->
      <div v-if="boostPlan" class="boost-bar">
        <div class="boost-main">
          <span class="boost-name">加油包</span>
          <span class="boost-price">¥{{ Number(boostPlan.priceYuan).toFixed(0) }}</span>
          <span class="boost-qty">= {{ fmt(boostPlan.weeklyCredits) }} 积分一次性 · 约 {{ fmt(roundsOf(boostPlan.weeklyCredits)) }} 轮</span>
        </div>
        <span class="boost-desc">{{ boostPlan.description || '池尽顶上，不受窗口限制' }}</span>
        <div class="boost-actions">
          <!-- U-23：一屏只留一个实心主钮（推荐档）；加油包改 warning 描边，不再与订阅钮抢实心 -->
          <el-button
            v-if="showCommercial"
            v-hasPermi="['smartdock:aicredit:subscribe']"
            type="warning"
            plain
            :loading="busy === 'boost'"
            @click="onBoost(false)"
          >
            购买 · 扣钱包 ¥{{ Number(boostPlan.priceYuan).toFixed(0) }}
          </el-button>
          <el-button v-hasPermi="['smartdock:aicredit:plan-edit']" size="small" text type="primary" @click="onBoost(true)">赠送</el-button>
          <el-button v-hasPermi="['smartdock:aicredit:plan-edit']" size="small" text @click="openPlanEdit(boostPlan)">改价</el-button>
        </div>
      </div>
    </el-card>

    <!-- 业务批8 Q4：套餐编辑弹窗（任何参数可改，仅超管；kind/planCode 技术键只读防断链） -->
    <el-dialog v-model="planEdit.visible" :title="`编辑套餐 · ${planEdit.form.planCode || ''}`" width="760px" append-to-body>
      <el-alert
        v-if="planEdit.activeCount > 0"
        type="warning"
        :closable="false"
        show-icon
        :title="`此档当前有 ${planEdit.activeCount} 家租户正在订阅，保存后新配额立即对它们生效（已扣费用不退）。`"
        class="edit-alert"
      />
      <el-form :model="planEdit.form" label-width="130px" size="default">
        <el-form-item label="套餐类型">
          <span class="ui-pill ui-pill--muted">
            {{ planEdit.form.kind === 'BOOST' ? '加油包' : '订阅档' }}
          </span>
          <span class="edit-ro-hint">类型与编码是技术键，不可改（改了会让存量订阅断链）</span>
        </el-form-item>
        <el-form-item label="套餐名称"><el-input v-model="planEdit.form.planName" maxlength="60" /></el-form-item>
        <el-form-item label="售价（元）"><el-input-number v-model="planEdit.form.priceYuan" :min="0" :precision="2" :step="10" /></el-form-item>
        <el-form-item :label="planEdit.form.kind === 'BOOST' ? '积分量（一次性）' : '每周积分池'">
          <el-input-number v-model="planEdit.form.weeklyCredits" :min="0" :step="500" />
        </el-form-item>
        <template v-if="planEdit.form.kind !== 'BOOST'">
          <el-form-item label="窗口上限（积分）">
            <el-input-number v-model="planEdit.form.windowCredits" :min="0" :step="100" />
            <span class="edit-ro-hint">防刷：滚动窗口内最多可用量，建议=周池 20%</span>
          </el-form-item>
          <el-form-item label="窗口时长（小时）"><el-input-number v-model="planEdit.form.windowHours" :min="1" :max="48" /></el-form-item>
          <el-form-item label="订阅时长（周）"><el-input-number v-model="planEdit.form.durationWeeks" :min="1" :max="52" /></el-form-item>
          <el-form-item label="整周期总额度">
            <el-input-number v-model="planEdit.form.totalCredits" :min="0" :step="1000" />
            <span class="edit-ro-hint"
              >留空=按 每周×周数 推导（当前推导值
              {{ fmt(Number(planEdit.form.weeklyCredits || 0) * Number(planEdit.form.durationWeeks || 0)) }}）；填了以填写值为准</span
            >
          </el-form-item>
          <el-form-item label="每日联网次数/人">
            <el-input-number v-model="planEdit.form.websearchLimitPerUserDaily" :min="0" :step="10" />
            <span class="edit-ro-hint">0=跟随租户默认</span>
          </el-form-item>
          <!-- 额度三级管控批 Q18=1：超管定价时顺手定建议值（Q4=3 的第三环）。
               注意它只用于「企业没设时兜底 / 企业页预填」，企业页三个档位按钮按周池÷人数现算，是另一个数 -->
          <el-form-item label="每人每日建议积分">
            <el-input-number v-model="planEdit.form.suggestedDailyCreditPerUser" :min="0" :max="100000" :step="10" />
            <span class="edit-ro-hint">0=没给建议（企业没设时落到平台兜底 100）；换套餐不会改企业已设的值</span>
          </el-form-item>
        </template>
        <el-form-item label="在售状态">
          <el-switch v-model="planEdit.enabled" active-text="在售" inactive-text="已下架" />
          <span class="edit-ro-hint">下架后租户不可再订阅；已订阅不受影响（step5 P2-5：超管视角仍可见此卡可再上架）</span>
        </el-form-item>
        <el-form-item label="副标语（卡片）"
          ><el-input v-model="planEdit.form.description" type="textarea" :rows="2" maxlength="300" show-word-limit
        /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="planEdit.visible = false">取消</el-button>
        <el-button type="primary" :loading="planEdit.saving" @click="onSavePlan">保存</el-button>
      </template>
    </el-dialog>

    <!-- 区2.5：模型倍率（业务批8 Q2；额度三级管控批 Q13=1 + Q22=1 拆成两列）
         Q13=1 要求「倍率表是唯一能改的地方」，所以这张表从只读改可编辑（改的只是手工系数），
         模型弹窗里的那格改为只读 + 「去调」链接（见 ai-config/index.vue）。
         Q13=1 另要求「0 个模型时也显示」——原来的 v-if="modelRates.length > 0" 会让新管理员
         永远看不到这张表，改由卡内空态提示。 -->
    <el-card shadow="never" class="dcs-ops-table-card">
      <template #header>
        <div class="card-head">
          <span>模型倍率</span>
          <!-- step5 P1-D3 回修：原「按模型名后缀 ×N 生效」与计费规则矛盾——免费由计费配置判定
               （FIXED_PER_CALL 且单价 0），带 :free 后缀的模型照样按 token 计费扣分（表内即有反例） -->
          <span class="head-sub">
            相对价 = 比基准（{{ rateBaselineName }}）贵多少，<b>只给人看</b>；扣分 = 一轮成本 × 100 × 平台系数
            {{ platformFactorText }} × 手工系数。一轮按「输入 2 万 token + 输出 800 token、缓存折扣不计」折算。
            模型倍率 = 一轮成本 ÷ 标准轮成本；选择器最终倍率 = 厂商倍率 × 模型倍率（本批只展示，不改扣费）
          </span>
        </div>
        <!-- 2026-12-17 模型倍率板 Q1-1：平台统一标准轮成本（默认 0.05 元/轮，仅平台管理员可改） -->
        <div class="rate-standard-row">
          <span class="rate-standard-label">标准轮成本</span>
          <template v-if="canEditStandardRoundCost">
            <el-input-number
              v-model="standardRoundCostEdit"
              :min="0.0001"
              :max="1000"
              :step="0.01"
              :precision="4"
              size="small"
              controls-position="right"
              style="width: 132px"
              aria-label="标准轮成本"
            />
            <span class="rate-standard-unit">元/轮</span>
            <el-button size="small" type="primary" :loading="standardRoundCostSaving" @click="onSaveStandardRoundCost">保存</el-button>
          </template>
          <template v-else>
            <b class="rate-standard-value">{{ standardRoundCostText }}</b>
            <span class="rate-standard-unit">元/轮</span>
          </template>
          <span class="rate-standard-tip">全平台统一 · 仅平台管理员可改</span>
        </div>
        <!-- 2026-11-26 活体实测（演示库默认模型是免费档，价目 0/0）：基准成本为 0 时相对价按定义算不出来，
             整列都是「—」。不解释的话看着像坏了——这里直说原因和怎么看；放在标准轮成本行之后，不挤配置行 -->
        <span v-if="baselineIsFree" class="head-warn">
          基准模型是免费档（价目 0 元），相对价算不出来（分母是 0），所以整列显示「—」；
          看「约积分/轮」那一列才是实际扣多少。换一个付费模型当默认后相对价自动恢复。
        </span>
      </template>
      <el-empty v-if="modelRates.length === 0" description="还没有可用的对话模型——先在「AI 模型与钥匙」接一个，这里就会出现它的相对价与每轮扣分" :image-size="72" />
      <!-- 业务批(1015) Q12：倍率表改厂商分组卡——后端 modelRates 平铺无序（模型裸 id+厂商裸 code
           散落各处），前端按厂商分组（组头=logo+中文名+模型数，含默认组置顶），组内排序：默认→免费→相对价升序 -->
      <!-- 业务反馈批1015c Q12(拍板A)三刀：①组头可折叠（默认只展开含默认模型的组，厂商多时
           不再全平铺）；②组内列严格对齐（列头一次，模型名长短不一时右缘不再参差）；
           ③徽章归一——免费=绿「免费」，其余=相对价单色阶 -->
      <div v-else class="rate-groups">
        <div v-for="g in rateGroups" :key="g.provider" class="rate-group">
          <button class="rate-ghead" type="button" :aria-expanded="!isRateCollapsed(g)" @click="toggleRate(g)">
            <ProviderLogo :provider="g.provider" :size="20" />
            <b>{{ providerNameOf(g.provider) }}</b>
            <span class="rate-gcount">{{ g.rows.length }} 个模型</span>
            <span v-if="g.hasDefault" class="ui-pill ui-pill--pos rate-gdef">含默认</span>
            <span class="rate-garrow" :class="{ open: !isRateCollapsed(g) }">▸</span>
          </button>
          <template v-if="!isRateCollapsed(g)">
            <div class="rate-cols rate-cols-4">
              <span>模型</span>
              <span class="ta-r">相对价</span>
              <span class="ta-r">约积分/轮</span>
              <span class="ta-r">倍率</span>
            </div>
            <div class="rate-gbody">
              <div v-for="row in g.rows" :key="row.configId" class="rate-grow rate-grow-4">
                <span class="rate-gname">
                  <span class="dcs-ops-id">{{ row.modelName }}</span>
                  <span v-if="row.isDefault" class="ui-pill ui-pill--pos rate-star">默认</span>
                  <span v-if="row.isBaseline" class="ui-pill rate-base">基准</span>
                </span>
                <!-- 相对价（只给人看）：基准自己 1.00×；算不出成本时「—」，绝不编数 -->
                <span class="rate-grel">
                  <span class="rate-grel-k">相对价 </span>
                  <template v-if="row.relativePrice == null">—</template>
                  <template v-else>×{{ row.relativePrice.toFixed(2) }}</template>
                </span>
                <!-- 约积分/轮（真扣）：免费档 0；积分价和人民币价都没有时显示「缺积分价」 -->
                <span class="rate-gcost">
                  <template v-if="row.free">不耗积分</template>
                  <template v-else-if="isRateMissing(row)">
                    <span
                      class="rate-dash"
                      :title="`「${row.modelName}」既没有独立积分价，也没有人民币价可换算——去「AI 模型与钥匙」补上就有数了`"
                      >—</span
                    >
                    <span class="rate-gmiss">缺积分价</span>
                  </template>
                  <template v-else>
                    <div>约 {{ row.perRound }} 积分/轮</div>
                    <div class="rate-psrc">来源：{{ pricingSourceLabel(row) }}</div>
                  </template>
                </span>
                <!-- 倍率（v3.0 Q3-1）：显式积分价 / 显式免费 / 缺价行只读，不再露改倍率按钮；
                     旧人民币价换算行保留「自动 / 手工 ×N + 改 / 恢复自动」 -->
                <span class="rate-gsrc">
                  <template v-if="row.manualAdjustable === false">
                    <el-tag v-if="row.free" size="small" type="success" effect="plain">免费</el-tag>
                    <span v-else-if="isRateMissing(row)" class="rate-auto">—</span>
                    <span v-else class="rate-auto">按积分价</span>
                  </template>
                  <template v-else-if="row.source === 'manual'">
                    <el-tag size="small" type="warning" effect="plain">手工 ×{{ row.manualFactor }}</el-tag>
                    <el-button
                      v-if="checkPermi(['smartdock:aicredit:plan-edit'])"
                      link
                      type="primary"
                      size="small"
                      :loading="rateSavingId === row.configId"
                      @click="onResetRate(row)"
                      >恢复自动</el-button
                    >
                  </template>
                  <template v-else>
                    <el-tag v-if="row.free" size="small" type="success" effect="plain">免费</el-tag>
                    <span v-else class="rate-auto">自动</span>
                    <el-button
                      v-if="checkPermi(['smartdock:aicredit:plan-edit'])"
                      link
                      type="primary"
                      size="small"
                      @click="openRateEdit(row)"
                      >改</el-button
                    >
                  </template>
                </span>
              </div>
            </div>
          </template>
        </div>
      </div>
    </el-card>

    <!-- Q13=1：改手工系数的小弹层——只改这一列，不动价目表（价目表是给厂商调价用的入口） -->
    <el-dialog v-model="rateEdit.open" title="改这个模型的手工系数" width="440px" append-to-body>
      <el-form label-width="96px">
        <el-form-item label="模型">
          <span class="dcs-ops-id">{{ rateEdit.modelName }}</span>
        </el-form-item>
        <el-form-item label="手工系数">
          <el-input-number v-model="rateEdit.value" :min="0.1" :max="100" :step="0.1" :precision="2" style="width: 160px" />
        </el-form-item>
      </el-form>
      <div class="rate-edit-tip">
        扣分 = 一轮成本 × 100 × 平台系数 {{ platformFactorText }} × 这个数。填 1 = 按成本价（等于「自动」）。
      </div>
      <template #footer>
        <el-button @click="rateEdit.open = false">取消</el-button>
        <el-button type="primary" :loading="rateSavingId === rateEdit.configId" @click="onSaveRate">保存</el-button>
      </template>
    </el-dialog>

    <!-- 区3：流水对账（业务批7 Q4 真分页；业务批8 Q3 汇总条+扣分红+入账显量） -->
    <el-card shadow="never" class="dcs-ops-table-card">
      <template #header>
        <div class="card-head">
          <span
            >积分流水<span class="head-sub" style="margin-left: 8px">共 {{ fmt(ledgerTotal) }} 条</span></span
          >
          <!-- 菜单IA重组批3(2026-10-16)：钱包账|积分账两本账打通——完整流水对账入口指向账户与账单；
               深审回修(P2-6)：无钱包流水权限（租户管理员视角）不亮入口，其本页即完整积分账 -->
          <el-button
            v-if="checkPermi(['smartdock:wallet-ledger:list'])"
            link
            type="primary"
            size="small"
            style="margin-left: 14px"
            @click="router.push('/tenant/account-billing?tab=ledger')"
            >完整积分账 →</el-button
          >
          <div class="ledger-filter">
            <!-- 业务批8 Q6：双视角——租户全景 / 只看我的（管理员看全租户账，个人核对自分） -->
            <el-radio-group v-model="ledgerView" @change="onSwitchView">
              <el-radio-button value="tenant">租户全景</el-radio-button>
              <el-radio-button value="mine">只看我的</el-radio-button>
            </el-radio-group>
            <el-select
              v-if="ledgerView === 'tenant'"
              v-model="ledgerUserId"
              style="width: 150px"
              filterable
              clearable
              placeholder="全部人员"
              @change="onSearch"
            >
              <el-option v-for="u in ledgerUsers" :key="u.userId" :label="u.nickName" :value="u.userId" />
            </el-select>
            <el-select v-model="ledgerBiz" style="width: 120px" @change="onSearch">
              <el-option label="全部类型" value="" />
              <el-option label="消耗" value="DEDUCT" />
              <el-option label="加油包" value="BOOST" />
              <el-option label="订阅入账" value="SUBSCRIBE" />
              <el-option label="调整" value="ADJUST" />
            </el-select>
            <el-date-picker
              v-model="ledgerRange"
              type="daterange"
              value-format="YYYY-MM-DD"
              range-separator="~"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              style="width: 240px"
              @change="onSearch"
            />
            <el-button :icon="Refresh" @click="onSearch">搜索</el-button>
            <el-button @click="resetLedgerFilter">重置</el-button>
            <!-- AI 缺口批 Q7：按当前筛选导出流水 Excel（与列表同口径，上限 1 万行） -->
            <el-button :icon="Download" @click="exportLedger">导出 Excel</el-button>
          </div>
        </div>
      </template>
      <!-- 业务批8 Q3：汇总条——本周消耗 + 周池剩余（账单感；数据源 summary 同口现算）。
           step5 P1-D1 回修：汇总带是全租户口径，「只看我的」视角下表格只剩本人行，租户数字会与
           表格对不上造成误导——个人视角隐藏汇总带，换一行灰字指路 -->
      <!-- 题5-② 汇总带收到 2 格：「本月消耗」降级进本周格的 hint（明细在下方流水表） -->
      <div v-if="ledgerView === 'tenant'" class="ui-kpi-strip ledger-summary">
        <div class="ui-kpi">
          <span class="ui-kpi__label">全租户 · 本周消耗</span>
          <strong class="ui-kpi__value">{{ summary.weekSpent > 0 ? `-${fmt(summary.weekSpent)}` : '0' }}</strong>
          <span class="ui-kpi__hint">本月 {{ summary.monthSpent > 0 ? `-${fmt(summary.monthSpent)}` : '0' }}</span>
        </div>
        <div class="ui-kpi">
          <span class="ui-kpi__label">本周剩余（周池）</span>
          <strong class="ui-kpi__value">{{ fmt(Math.max(0, summary.weeklyCap - summary.weeklyUsed)) }}</strong>
        </div>
      </div>
      <div v-else class="ledger-summary-mine">汇总带为全租户口径，与「只看我的」列表对不上——切回「租户全景」查看汇总</div>
      <div class="ledger-table-wrap">
        <el-table v-loading="ledgerLoading" :data="ledgerRows" class="ui-table">
          <el-table-column label="时间" prop="createTime" width="170" />
          <el-table-column label="消耗人" width="110" show-overflow-tooltip>
            <template #default="{ row }">
              <span>{{ row.operatorName || '--' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="90" align="center">
            <template #default="{ row }">
              <span class="ui-pill" :class="pillOf(bizTag(row.bizType).tone)">{{ bizTag(row.bizType).label }}</span>
            </template>
          </el-table-column>
          <el-table-column label="积分" width="170" align="right">
            <template #default="{ row }">
              <div>
                <!-- 业务批8 Q3：扣分从蓝改红（与钱包流水页「支出红/收入绿」统一）；
                     订阅入账行从 remark 提取真实量显示（此前显示「—」，本该最喜庆的行反而空着） -->
                <span v-if="row.bizType === 'DEDUCT'" class="ded-num">-{{ fmt(row.credits) }}</span>
                <span v-else-if="row.bizType === 'SUBSCRIBE' && subscribeAmountOf(row)" class="add-num">
                  +{{ fmt(subscribeAmountOf(row)!.perWeek) }}<span class="add-sub"> ×{{ subscribeAmountOf(row)!.weeks }}周</span>
                </span>
                <span v-else-if="row.credits > 0" class="add-num">+{{ fmt(row.credits) }}</span>
                <span v-else class="add-none">—</span>
              </div>
              <!-- 业务批7 Q4：扣减构成从独立列并入小字（「来源拆分」列整列下线——看不懂的是列名） -->
              <div v-if="row.bizType === 'DEDUCT' && row.credits > 0" class="credit-src">
                {{ row.tankCredits > 0 ? `周池 ${fmt(row.weeklyCredits)} · 加油包 ${fmt(row.tankCredits)}` : `周池 ${fmt(row.weeklyCredits)}` }}
              </div>
            </template>
          </el-table-column>
          <!-- 额度三级管控批（Q17=1）：流水加「模型 / 倍率 / 一轮成本」三列——都是<b>结算快照</b>，
               改倍率后旧流水这三个数一个字不动（历史行三列都是 NULL，显示「—」不追填） -->
          <el-table-column label="模型" width="150" show-overflow-tooltip>
            <template #default="{ row }">
              <span v-if="row.bizType === 'DEDUCT'" class="dcs-ops-id">{{ row.modelName || '—' }}</span>
              <span v-else class="ledger-dash">—</span>
            </template>
          </el-table-column>
          <el-table-column label="倍率" width="80" align="right">
            <template #default="{ row }">
              <span v-if="row.bizType === 'DEDUCT' && row.creditMultiplier != null" class="ledger-num">
                ×{{ Number(row.creditMultiplier).toFixed(2) }}
              </span>
              <span v-else class="ledger-dash">—</span>
            </template>
          </el-table-column>
          <el-table-column label="一轮成本" width="100" align="right">
            <template #default="{ row }">
              <span v-if="row.bizType === 'DEDUCT' && row.unitPrice != null" class="ledger-num">
                ¥{{ Number(row.unitPrice).toFixed(4) }}
              </span>
              <span v-else class="ledger-dash">—</span>
            </template>
          </el-table-column>
          <el-table-column label="场景" width="170" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="dcs-ops-id">{{ sceneLabel(row) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="说明" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">
              <span>{{ row.remark || (row.bizType === 'DEDUCT' ? '助手对话消耗' : '--') }}</span>
            </template>
          </el-table-column>
          <template #empty>
            <div class="ui-empty">
              <p class="ui-empty__title">暂无积分流水</p>
              <p class="ui-empty__hint">订阅并产生一次助手对话后，可在此对账</p>
            </div>
          </template>
        </el-table>
      </div>
      <div class="ledger-pager">
        <el-pagination
          v-model:current-page="ledgerPage.pageNum"
          v-model:page-size="ledgerPage.pageSize"
          background
          layout="total, prev, pager, next, sizes"
          :page-sizes="[10, 20, 50]"
          :total="ledgerTotal"
          @current-change="loadLedger"
          @size-change="onSearch"
        />
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { Refresh, Download } from '@element-plus/icons-vue';
// 业务批(1015) Q12：厂商分组卡复用 ai-config 的 logo 组件与 presets 中文名目录
import ProviderLogo from '../ai-config/ProviderLogo.vue';
import { listAiProviderPresets, type AiProviderPresetVO } from '@/api/smartdock/ai';
import {
  getCreditPlans,
  subscribeCreditPlan,
  boostCreditPlan,
  changeCreditPlan,
  saveCreditPlan,
  changeCreditPlanStatus,
  listCreditLedger,
  listLedgerUsers,
  getModelRates,
  updateModelMultiplier,
  updateStandardRoundCost,
  type ModelRateVO,
  type CreditPlanVO,
  type CreditSummaryVO,
  type CreditLedgerVO,
  type CreditPlanSaveBO
} from '@/api/smartdock/ai-credit';
import { checkPermi } from '@/utils/permission';
import { useUserStore } from '@/store/modules/user';
import { useDeploymentStore } from '@/store/modules/deployment';
import { canShowCommercialEntry } from '@/utils/commercialEntry';

defineOptions({ name: 'AiCredit' });

const router = useRouter();
const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const userStore = useUserStore();
const deploymentStore = useDeploymentStore();
/** Q4-1：自托管默认不展示套餐购买/升配入口（未来商业形态再按权限放行） */
const showCommercial = computed(() => canShowCommercialEntry(deploymentStore.mode, userStore.permissions));

const loading = ref(false);
const plans = ref<CreditPlanVO[]>([]);
const summary = ref<CreditSummaryVO>({
  subscribed: false,
  planCode: null,
  planName: null,
  endTime: null,
  weeklyUsed: 0,
  weeklyCap: 0,
  windowUsed: 0,
  windowCap: 0,
  windowHours: 5,
  tankBalance: 0,
  weekStart: '',
  weekSpent: 0,
  monthSpent: 0,
  totalQuota: 0,
  termUsed: 0
});
/** 计费批 Q14：余额兜底开关（/plans 一并下发；决定套餐用完后会不会扣余额） */
const fallbackEnabled = ref(false);
/** 五审回修（step5 P2-1）：下单按钮防连点（确认弹窗取消会抛 rejection，须 finally 复位） */
const busy = ref<string | null>(null);
/** 业务批8 Q4：各档在订租户数（超管改价影响提示） */
const planActiveCounts = ref<Record<string, number>>({});
/** Q8：技术参数折叠（5 小时窗口 / 整周期总额 / 扣减顺序）默认收起，不挡主路径 */
const techOpen = ref<string[]>([]);
/** 业务批8 Q4：套餐编辑弹窗（任何参数可改；kind/planCode 只读） */
const planEdit = reactive({
  visible: false,
  saving: false,
  activeCount: 0,
  /** step5 P2-5：在售状态独立于 BO（后端 change-status 独立接口） */
  enabled: true,
  form: {} as CreditPlanSaveBO
});

const ledgerLoading = ref(false);
const ledgerRows = ref<CreditLedgerVO[]>([]);
const ledgerBiz = ref('');
/** 业务批7 Q4：真分页 + 时间范围筛选（后端半开区间 [当天 00:00, 次日 00:00)——k3 P3 勘误：非闭区间） */
const ledgerRange = ref<[string, string] | null>(null);
const ledgerTotal = ref(0);
const ledgerPage = reactive({ pageNum: 1, pageSize: 20 });
/** 业务批8 Q6：双视角（tenant=租户全景默认 / mine=只看我的）+ 按人筛选 */
const ledgerView = ref<'tenant' | 'mine'>('tenant');
const ledgerUserId = ref<number | null>(null);
const ledgerUsers = ref<Array<{ userId: number; nickName: string }>>([]);
/** 业务批8 Q2：模型积分倍率表 */
const modelRates = ref<ModelRateVO[]>([]);
/** 徽章归一（业务反馈批1015c Q12 + 全站 UI 契约 §2.6）：免费=成功药丸，×N 只按四组语义药丸
 *  分档（×1/×2 中性、×3 警告、≥×4 危险），不再自造蓝色阶（契约明令禁止四档蓝阶） */
const ratePillClass = (m: number): string => (m >= 4 ? 'ui-pill--neg' : m >= 3 ? 'ui-pill--warn' : 'ui-pill--muted');
/** Q12 折叠：用户手动开合过的组记名册（自动收起只发生在首次加载，不覆盖用户选择）。
 *  ⚠必须是 reactive Set：模板折叠态读 isRateCollapsed()→rateCollapsed.has()，
 *  普通 Set 变更不触发重渲染=点击组头无反应（1015c 批①第二次热修实录：
 *  TDZ 修复后首次暴露——首渲染折叠对是因为 immediate watch 在渲染前已填好，
 *  一次性读值不需要响应式，点击变更才需要） */
const rateTouched = reactive(new Set<string>());
const rateCollapsed = reactive(new Set<string>());
/** 默认只展开含默认模型的组——无默认的厂商组收起一行（logo+名+模型数）。
 *  ⚠watch 必须挂在 rateGroups 定义之后：immediate 首拍立即读源，挂在定义前=TDZ 白屏
 *  （1015c 批①热修实录：本块原在 rateTouched/rateCollapsed 声明处，致整页白屏） */
const isRateCollapsed = (g: { provider: string }) => rateCollapsed.has(g.provider);
const toggleRate = (g: { provider: string }) => {
  rateTouched.add(g.provider);
  if (rateCollapsed.has(g.provider)) {
    rateCollapsed.delete(g.provider);
  } else {
    rateCollapsed.add(g.provider);
  }
};

const subscribePlans = computed(() => plans.value.filter((p) => p.kind === 'SUBSCRIBE'));
const boostPlan = computed(() => plans.value.find((p) => p.kind === 'BOOST'));
/**
 * 业务批8 Q4：「最受欢迎」中间档（行为经济学锚定——三档同构+中间档高亮是 GLM/Stripe
 * 定价页通则）。通用判定：按价格升序取中间位；少于 3 档不挂角标（避免两档时武断）。
 */
const recommendedPlanCode = computed(() => {
  const sorted = [...subscribePlans.value].sort((a, b) => a.priceYuan - b.priceYuan);
  return sorted.length >= 3 ? (sorted[Math.floor(sorted.length / 2)]?.planCode ?? null) : null;
});
/** 业务批8 Q8：轮数宣传口径——实测均值约 1.3 积分/轮（取整百，下限口径诚实标注）。
 *  step5 P2-3 回修：订阅卡与加油包横条共用本函数（此前加油包裸除 1.3 出 3,846
 *  与订阅卡取整百口径同页打架） */
const roundsOf = (credits: number) => Math.max(100, Math.round(credits / 1.3 / 100) * 100);
const roundsPerWeek = (p: CreditPlanVO) => roundsOf(p.weeklyCredits);
/**
 * 业务批(1015) Q8：两池进度条/数字改「剩余」口径——旧「已用」口径与会话状态卡
 * （剩余%）同屏反向（一个剩 98% 一个用 2%），用户实测以为是数据打架；统一后
 * 条=剩余量（满条=满池），已用进 hint；打分席位 P2 的 minVisiblePct 随口径一并退役
 */
const weeklyLeft = computed(() => Math.max(0, summary.value.weeklyCap - summary.value.weeklyUsed));
/** Q12：套餐有效总额（显式 totalCredits 优先，否则 每周×周数 推导） */
const planTotal = (p: CreditPlanVO) =>
  Number(p.totalCredits) > 0 ? Number(p.totalCredits) : Number(p.weeklyCredits || 0) * Number(p.durationWeeks || 0);
/** Q12：整周期剩余与已用%（先软后硬：展示口径，不参与扣费闸） */
const totalRemaining = computed(() => Math.max(0, (summary.value.totalQuota || 0) - (summary.value.termUsed || 0)));
/** 业务批(1029)回修：hint 的「已用%」独立成口径——不能再拿剩余%当已用% */
const totalUsedPct = computed(() =>
  summary.value.totalQuota > 0 ? Math.min(100, Math.round((summary.value.termUsed / summary.value.totalQuota) * 100)) : 0
);
const windowLeft = computed(() => Math.max(0, summary.value.windowCap - summary.value.windowUsed));
/** 计费批 Q6=1：周池从订阅开始时刻滚动 7 天——下次恢复 = weekStart + 7 天 */
const nextWeekStartText = computed(() => {
  const raw = summary.value.weekStart;
  if (!raw) return '--';
  const d = new Date(String(raw).replace(' ', 'T'));
  if (isNaN(d.getTime())) return '--';
  d.setDate(d.getDate() + 7);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${d.getMonth() + 1}月${d.getDate()}日 ${hh}:${mm}`;
});

const headerMetrics = computed(() => [
  {
    label: '订阅状态',
    value: summary.value.subscribed ? summary.value.planName || '已订阅' : '未订阅',
    hint: summary.value.subscribed ? `有效期至 ${summary.value.endTime || '--'}` : '助手对话按钱包余额计费',
    tone: (summary.value.subscribed ? 'success' : 'neutral') as 'success' | 'neutral'
  },
  {
    label: '扣费方式',
    value: summary.value.subscribed ? (fallbackEnabled.value ? '套餐 + 余额' : '套餐积分') : '钱包余额',
    hint: summary.value.subscribed
      ? fallbackEnabled.value
        ? '套餐用完自动扣余额（余额兜底已开）'
        : '套餐用完暂停，不扣余额（余额兜底未开）'
      : '按实际用量扣钱包（元）',
    tone: (summary.value.subscribed ? 'primary' : 'neutral') as 'primary' | 'neutral'
  }
  // 打分席位 P1 回修（2026-10-15）：头部原第三/四/五卡（周池剩余/窗口用量/加油包余额）与
  // 下方「当前状态」卡三本账完全同数重复，同屏两份数字违背工作面高密度原则——数字唯一权威归当前状态卡
]);

const fmt = (n?: number | null) => `${Number(n || 0).toLocaleString('zh-CN')}`;
const shortDate = (s?: string | null) => (s ? String(s).slice(0, 10) : '--');
const bizTag = (t: string) => {
  const map: Record<string, { label: string; tone: 'info' | 'warning' | 'success' | 'primary' }> = {
    DEDUCT: { label: '消耗', tone: 'primary' },
    BOOST: { label: '加油包', tone: 'warning' },
    SUBSCRIBE: { label: '订阅入账', tone: 'success' },
    ADJUST: { label: '调整', tone: 'info' },
    TEST: { label: '测试', tone: 'info' }
  };
  return map[t] || { label: t || '--', tone: 'info' };
};
/** 既有语义色 → 统一药丸四组（契约 §2.6：一屏只有一种药丸形态） */
const pillOf = (tone?: string): string =>
  tone === 'success' ? 'ui-pill--pos' : tone === 'warning' ? 'ui-pill--warn' : tone === 'danger' ? 'ui-pill--neg' : 'ui-pill--muted';

const loadPlans = async () => {
  loading.value = true;
  try {
    const res: any = await getCreditPlans();
    plans.value = res.data?.plans || [];
    summary.value = res.data?.summary || summary.value;
    fallbackEnabled.value = !!res.data?.walletFallbackEnabled;
    planActiveCounts.value = res.data?.planActiveCounts || {};
  } finally {
    loading.value = false;
  }
};

const loadLedger = async () => {
  ledgerLoading.value = true;
  try {
    const res: any = await listCreditLedger({
      bizType: ledgerBiz.value || undefined,
      beginTime: ledgerRange.value?.[0] || undefined,
      endTime: ledgerRange.value?.[1] || undefined,
      // 业务批8 Q6 双视角：只看我的=后端按登录人过滤；全景可叠加按人筛选
      onlyMine: ledgerView.value === 'mine' || undefined,
      userId: ledgerView.value === 'tenant' ? ledgerUserId.value || undefined : undefined,
      pageNum: ledgerPage.pageNum,
      pageSize: ledgerPage.pageSize
    });
    ledgerRows.value = res.data?.rows || [];
    ledgerTotal.value = Number(res.data?.total || 0);
  } finally {
    ledgerLoading.value = false;
  }
};

/** 业务批8 Q6：视角切换——回第一页并同步人员下拉数据 */
const onSwitchView = () => {
  ledgerUserId.value = null;
  onSearch();
  void loadLedgerUsers();
};

/** AI 缺口批 Q7（2026-10-14）：按当前筛选导出积分流水 Excel（与 /ledger 同口径） */
const exportLedger = () => {
  proxy?.download(
    '/ai-credit/ledger/export',
    {
      bizType: ledgerBiz.value || undefined,
      beginTime: ledgerRange.value?.[0] || undefined,
      endTime: ledgerRange.value?.[1] || undefined,
      onlyMine: ledgerView.value === 'mine' || undefined,
      userId: ledgerView.value === 'tenant' ? ledgerUserId.value || undefined : undefined
    },
    `积分流水_${new Date().getTime()}.xlsx`
  );
};

const loadLedgerUsers = async () => {
  const res: any = await listLedgerUsers();
  ledgerUsers.value = res.data || [];
};

/** 筛选条件变化：翻回第一页再查 */
const onSearch = () => {
  ledgerPage.pageNum = 1;
  void loadLedger();
};

const resetLedgerFilter = () => {
  ledgerBiz.value = '';
  ledgerRange.value = null;
  onSearch();
};

/**
 * 业务批8 Q3：订阅入账行的真实量展示——SUBSCRIBE 行 credits=0（量在 remark
 * 「订阅 XX（25000 积分/周 × 12 周）」里，weekly/tank 拆分列语义是扣减来源不能占用），
 * 前端从 remark 正则提取；解析不出返回 null 显示「—」。
 */
const subscribeAmountOf = (row: CreditLedgerVO): { perWeek: number; weeks: number } | null => {
  const m = (row.remark || '').match(/([\d,]+)\s*积分\/周\s*×\s*(\d+)\s*周/);
  if (!m) return null;
  return { perWeek: Number(m[1].replace(/,/g, '')), weeks: Number(m[2]) };
};

/**
 * 业务批7 Q4：场景串中文化——内部标识 assist:chat:seq42|sidecar:followup|est 不再直出。
 * 形态：AI 对话 · 第42轮 / 追问建议 · 第42轮 / 会话起名 · 第1轮（估算行如实标注）
 */
const sceneLabel = (row: CreditLedgerVO): string => {
  const s = row.scene;
  if (!s) {
    return row.bizType === 'SUBSCRIBE' ? '订阅' : row.bizType === 'BOOST' ? '加油包' : '--';
  }
  const est = s.includes('|est');
  const base = s.replace(/\|est/g, '');
  const seqMatch = base.match(/^assist:chat:seq(\d+)/);
  const seq = seqMatch ? ` · 第${seqMatch[1]}轮` : '';
  let name = 'AI 对话';
  if (base.includes('sidecar:followup')) {
    name = '追问建议';
  } else if (base.includes('sidecar:title')) {
    name = '会话起名';
  } else if (base.includes('sidecar')) {
    name = '附带小任务';
  }
  return `${name}${seq}${est ? '（估算）' : ''}`;
};

const reloadAll = () => {
  loadPlans();
  loadLedger();
  void loadLedgerUsers();
  void loadModelRates();
};

let modelRatesSeq = 0;
const loadModelRates = async () => {
  const seq = ++modelRatesSeq;
  const res: any = await getModelRates();
  // 快速切页/连续刷新时丢弃旧响应，避免旧值覆盖新值
  if (seq !== modelRatesSeq) return;
  // Q13=1 + Q22=1：接口从「数组」改成 { rows, platformFactor }——两个数对不上时表头能解释
  const d = res.data || {};
  modelRates.value = Array.isArray(d) ? d : (d.rows || []);
  platformFactor.value = Array.isArray(d) ? 1 : Number(d.platformFactor ?? 1);
  // 2026-12-17 模型倍率板 Q1-1：标准轮成本随包下发（默认 0.05）
  const cost = Array.isArray(d) ? 0.05 : Number(d.standardRoundCost ?? 0.05);
  standardRoundCost.value = Number.isFinite(cost) && cost > 0 ? cost : 0.05;
  standardRoundCostEdit.value = standardRoundCost.value;
};
/** 平台加价系数（Q22=1）：表头与改倍率弹窗都要写出来，否则「扣分」这个数没人能复核 */
const platformFactor = ref(1);
const platformFactorText = computed(() => `×${platformFactor.value}`);
/** 标准轮成本（模型倍率板 Q1-1）：全平台一个值，默认 0.05 元/轮 */
const standardRoundCost = ref(0.05);
const standardRoundCostEdit = ref(0.05);
const standardRoundCostSaving = ref(false);
/** 平台管理员线索（仅决定页面是否展示编辑控件；真正拦截在后端 403） */
const isPlatformAdminHint = computed(
  () =>
    String(userStore.userId ?? '') === '1' ||
    userStore.roles.includes('superadmin') ||
    (userStore.permissions || []).includes('*:*:*')
);
const canEditStandardRoundCost = computed(
  () => checkPermi(['smartdock:aicredit:plan-edit']) && isPlatformAdminHint.value
);
const standardRoundCostText = computed(() => {
  const n = Number(standardRoundCost.value);
  return Number.isFinite(n) ? String(n) : '0.05';
});
const onSaveStandardRoundCost = async () => {
  if (!canEditStandardRoundCost.value) {
    ElMessage.error('标准轮成本为全平台配置，仅平台管理员可改');
    return;
  }
  const value = Number(standardRoundCostEdit.value);
  if (!Number.isFinite(value) || value < 0.0001 || value > 1000) {
    ElMessage.error('标准轮成本须在 0.0001 到 1000 元/轮之间');
    return;
  }
  standardRoundCostSaving.value = true;
  let saved = false;
  try {
    await updateStandardRoundCost(value);
    saved = true;
    ElMessage.success('标准轮成本已保存——模型倍率按新值重算（不改实际扣费）');
  } catch (e) {
    ElMessage.error((e as { msg?: string })?.msg || '保存失败，请稍后再试');
  } finally {
    standardRoundCostSaving.value = false;
  }
  // 保存已成功但刷新失败时不能再报「保存失败」，只提示手动刷新
  if (saved) {
    try {
      await loadModelRates();
    } catch {
      ElMessage.warning('已保存，但列表刷新失败，请手动刷新');
    }
  }
};
/** 基准模型名（相对价的分母）：表头写清楚，否则「×8.69」不知道比谁贵 */
const rateBaselineName = computed(() => modelRates.value.find((r) => r.isBaseline)?.modelName || '平台默认模型');
/**
 * 基准模型是不是免费档（价目 0 元）。免费档做分母时相对价恒为「—」——
 * 2026-11-26 活体实测演示库就是这个状态（默认模型 poolside/laguna…:free，价目 0/0），
 * 整列「—」看着像功能坏了，必须在表头说明原因（不是代码错，是基准成本真是 0）。
 */
const baselineIsFree = computed(() => {
  const base = modelRates.value.find((r) => r.isBaseline);
  return !!base && (base.free === true || base.perRound === 0);
});
function pricingSourceLabel(row: ModelRateVO): string {
  if (row.pricingSource === 'FREE') return '免费';
  if (row.pricingSource === 'CREDIT_PRICE') return '积分价';
  if (row.pricingSource === 'CNY_FALLBACK' || row.pricingSource === 'CNY_PRICE') return '人民币价换算';
  if (row.pricingSource === 'MISSING') return '缺积分价';
  if (row.free) return '免费';
  return row.costKnown === false ? '缺积分价' : '人民币价换算';
}
function isRateMissing(row: ModelRateVO): boolean {
  return !row.free && (row.costKnown === false || row.pricingSource === 'MISSING');
}
/** 改手工系数（Q13=1） */
const rateSavingId = ref<number | null>(null);
const rateEdit = reactive({ open: false, configId: 0, modelName: '', value: 1 });
const openRateEdit = (row: ModelRateVO) => {
  if (row.manualAdjustable === false) return;
  rateEdit.open = true;
  rateEdit.configId = row.configId;
  rateEdit.modelName = row.modelName;
  rateEdit.value = Number(row.manualFactor ?? 1);
};
const onSaveRate = async () => {
  rateSavingId.value = rateEdit.configId;
  try {
    await updateModelMultiplier(rateEdit.configId, rateEdit.value);
    ElMessage.success('已保存——下一轮对话起按新系数扣分，历史流水不受影响');
    rateEdit.open = false;
    await loadModelRates();
  } catch (e) {
    ElMessage.error((e as { msg?: string })?.msg || '保存失败，请稍后再试');
  } finally {
    rateSavingId.value = null;
  }
};
const onResetRate = async (row: ModelRateVO) => {
  if (row.manualAdjustable === false) return;
  try {
    await ElMessageBox.confirm(
      `把「${row.modelName}」的手工系数清掉，回到按官方价自动算？（下一轮起生效）`,
      '恢复自动',
      { type: 'warning', confirmButtonText: '恢复自动', cancelButtonText: '再想想' }
    );
  } catch {
    return;
  }
  rateSavingId.value = row.configId;
  try {
    await updateModelMultiplier(row.configId, null);
    ElMessage.success('已恢复自动');
    await loadModelRates();
  } catch (e) {
    ElMessage.error((e as { msg?: string })?.msg || '操作失败，请稍后再试');
  } finally {
    rateSavingId.value = null;
  }
};

/** 业务批(1015) Q12：presets 中文名目录（logo 落名与 ai-config 厂商中心同源） */
const providerPresets = ref<AiProviderPresetVO[]>([]);
const providerNameOf = (p: string) => providerPresets.value.find((x) => x.provider === p)?.providerName || p;
const loadProviderPresets = async () => {
  try {
    const res: any = await listAiProviderPresets();
    providerPresets.value = res.data || [];
  } catch {
    /* 目录拉不到时降级显示厂商代码 */
  }
};
/** 厂商分组 + 组内排序（默认 → 免费 → 相对价升序）；含默认的组置顶 */
interface RateGroup {
  provider: string;
  rows: typeof modelRates.value;
  hasDefault: boolean;
}
const rateGroups = computed<RateGroup[]>(() => {
  const map = new Map<string, typeof modelRates.value>();
  for (const r of modelRates.value) {
    const list = map.get(r.provider) ?? [];
    list.push(r);
    map.set(r.provider, list);
  }
  const groups = [...map.entries()].map(([provider, rows]) => {
    rows.sort(
      (a, b) => (b.isDefault ? 1 : 0) - (a.isDefault ? 1 : 0) || (a.free ? 0 : 1) - (b.free ? 0 : 1) || (a.relativePrice ?? 0) - (b.relativePrice ?? 0)
    );
    return { provider, rows, hasDefault: rows.some((r) => r.isDefault) };
  });
  groups.sort((a, b) => (b.hasDefault ? 1 : 0) - (a.hasDefault ? 1 : 0) || a.provider.localeCompare(b.provider));
  return groups;
});
/** Q12 折叠初始化：无默认模型的组自动收起（仅首次加载，用户开合过的组不覆盖）——
 *  挂在 rateGroups 定义之后（见上方 TDZ 警示注释） */
watch(
  rateGroups,
  (gs) => {
    for (const g of gs) {
      if (!g.hasDefault && !rateTouched.has(g.provider)) {
        rateCollapsed.add(g.provider);
      }
    }
  },
  { immediate: true }
);

/**
 * 计费批 Q13=1：是否显示「升配到本档」——已订阅、不是当前档、价格高于当前档、在售。
 * 降配不在这里出现（后端 409：当前周期继续用原套餐，到期后再选低档）。
 */
const canUpgrade = (p: CreditPlanVO) => {
  const cur = plans.value.find((x) => x.planCode === summary.value.planCode);
  return (
    summary.value.subscribed &&
    p.kind === 'SUBSCRIBE' &&
    p.enabled !== '0' &&
    p.planCode !== summary.value.planCode &&
    !!cur &&
    Number(p.priceYuan) > Number(cur.priceYuan)
  );
};

/** 计费批 Q13=1：升配（即时生效，按剩余周期补差价；已购部分不退款） */
const onUpgrade = async (p: CreditPlanVO) => {
  try {
    await proxy?.$modal.confirm(
      `确认升配到「${p.planName}」（¥${Number(p.priceYuan).toFixed(0)} / ${p.durationWeeks} 周）？\n` +
        `· 即时生效：只补差价（新价格 − 原套餐剩余周期折算价值，最低 0）\n` +
        `· 原套餐剩余周期按比例折算，不单独退款；费用从租户钱包扣除`
    );
  } catch {
    return;
  }
  busy.value = 'up:' + p.planCode;
  try {
    await changeCreditPlan(p.planCode, false);
    proxy?.$modal.msgSuccess(`已升配到 ${p.planName}（钱包已扣差价）`);
    reloadAll();
  } finally {
    busy.value = null;
  }
};

const onSubscribe = async (p: CreditPlanVO, grant = false) => {
  // step5 P2-4 回修：confirm 取消的 reject 必须吞掉（否则 unhandledrejection 控制台噪音）
  try {
    if (grant) {
      await proxy?.$modal.confirm(`确认为当前租户赠送开通「${p.planName}」（不扣钱包，每周 ${fmt(p.weeklyCredits)} 积分）？`);
    } else {
      await proxy?.$modal.confirm(
        `确认为当前租户订阅「${p.planName}」（¥${Number(p.priceYuan).toFixed(0)} / ${p.durationWeeks} 周，每周 ${fmt(p.weeklyCredits)} 积分）？\n· 费用将从租户钱包扣除 ¥${Number(p.priceYuan).toFixed(0)}（余额不足会提示，不会半单）\n· 订阅后助手对话先扣套餐积分；套餐用完是否扣余额由「余额兜底」开关决定`
      );
    }
  } catch {
    return;
  }
  busy.value = p.planCode;
  try {
    await subscribeCreditPlan(p.planCode, grant);
    proxy?.$modal.msgSuccess(grant ? `已赠送开通 ${p.planName}` : `已订阅 ${p.planName}（钱包已扣款）`);
    reloadAll();
  } finally {
    busy.value = null;
  }
};

const onBoost = async (grant = false) => {
  const p = boostPlan.value;
  if (!p) return;
  try {
    if (grant) {
      await proxy?.$modal.confirm(`确认赠送「${p.planName}」（不扣钱包，一次性 +${fmt(p.weeklyCredits)} 积分）？`);
    } else if (!summary.value.subscribed) {
      // dspro P1-3：没有生效订阅时买加油包=积分不会被消耗——确认弹窗明示，防「¥50 买到不生效权益」
      await proxy?.$modal.confirm(
        `当前没有生效套餐，购买的 ${fmt(p.weeklyCredits)} 积分要等订阅套餐后才会被使用。\n确认仍要购买「${p.planName}」（扣钱包 ¥${Number(p.priceYuan).toFixed(0)}）？`
      );
    } else {
      await proxy?.$modal.confirm(
        `确认购买「${p.planName}」（¥${Number(p.priceYuan).toFixed(0)}，一次性 +${fmt(p.weeklyCredits)} 积分，不受窗口限制）？\n· 费用将从租户钱包扣除 ¥${Number(p.priceYuan).toFixed(0)}`
      );
    }
  } catch {
    return;
  }
  busy.value = 'boost';
  try {
    await boostCreditPlan(p.planCode, grant);
    proxy?.$modal.msgSuccess(grant ? '加油包已赠送到账' : '加油包已到账（钱包已扣款）');
    reloadAll();
  } finally {
    busy.value = null;
  }
};

/** 业务批8 Q4：打开编辑弹窗（拷贝一份，取消不污染卡片数据） */
const openPlanEdit = (p: CreditPlanVO) => {
  planEdit.form = {
    id: p.id,
    planCode: p.planCode,
    kind: p.kind,
    planName: p.planName,
    priceYuan: Number(p.priceYuan),
    weeklyCredits: p.weeklyCredits,
    windowCredits: p.windowCredits,
    windowHours: p.windowHours,
    durationWeeks: p.durationWeeks,
    websearchLimitPerUserDaily: p.websearchLimitPerUserDaily,
    // 额度三级管控批 Q18=1：null 原样带进来（输入框显示空 = 没给建议），不要折成 0——0 与空在这里同义但空更诚实
    suggestedDailyCreditPerUser: p.suggestedDailyCreditPerUser ?? undefined,
    description: p.description
  };
  planEdit.enabled = p.enabled !== '0';
  planEdit.activeCount = planActiveCounts.value[p.planCode] || 0;
  planEdit.visible = true;
};

const onSavePlan = async () => {
  planEdit.saving = true;
  try {
    await saveCreditPlan(planEdit.form);
    // step5 P2-5：在售状态走独立接口，保存字段后按需同步
    if (planEdit.form.id) {
      const target = planEdit.enabled ? '1' : '0';
      const current = plans.value.find((x) => x.id === planEdit.form.id)?.enabled;
      if (current !== undefined && current !== target) {
        await changeCreditPlanStatus(planEdit.form.id, target as '0' | '1');
      }
    }
    proxy?.$modal.msgSuccess(`套餐「${planEdit.form.planCode}」已保存`);
    planEdit.visible = false;
    reloadAll();
  } finally {
    planEdit.saving = false;
  }
};

onMounted(() => {
  reloadAll();
  // 厂商目录是与租户无关的稳定全集：挂载拉一次即可，刷新按钮不再重复拉（m3 P2 回修）
  void loadProviderPresets();
});
</script>

<style scoped>
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
/* 2026-12-17 模型倍率板 Q1-1：卡头新增标准轮成本行后说明更长，标题不能被 flex 压成竖排单字 */
.card-head > span:first-child {
  flex-shrink: 0;
  white-space: nowrap;
}
/* 壳层留档批 题1A：手机档卡头竖排——横排时标题与右侧说明抢宽断字；
   竖排后标题一行读完、说明整行挪下 */
@media (max-width: 760px) {
  .card-head {
    flex-direction: column;
    align-items: flex-start;
    gap: 6px;
  }
}
.head-sub {
  font-size: 12px;
  color: var(--app-faint);
  font-weight: 400;
}
/* 基准是免费档时相对价整列「—」的原因说明（2026-11-26 活体实测补充）：
   不解释会被读成「功能坏了」。用告警色而非错误色——这不是错，是分母为 0。 */
.head-warn {
  display: block;
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-color-warning-dark-2, #b88230);
}
.rate-standard-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--app-muted);
}
.rate-standard-label {
  color: var(--app-text);
  font-weight: 500;
}
.rate-standard-value {
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.rate-standard-unit,
.rate-standard-tip {
  color: var(--app-faint);
  font-size: 12px;
}
.status-card :deep(.el-card__body) {
  padding-top: 12px;
}

/* ===== Q2：余额 Hero（主角 = 本周还能用多少 + 约多少轮） ===== */
.credit-hero {
  display: flex;
  align-items: stretch;
  gap: 0;
  margin-bottom: 12px;
  overflow: hidden;
  background: var(--app-surface);
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
}
.credit-hero__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 auto;
  min-width: 0;
  padding: 16px 20px;
}
.credit-hero__label {
  color: var(--app-faint);
  font-size: var(--dcs-font-sm);
  line-height: 1.3;
}
.credit-hero__value {
  color: var(--app-text);
  font-size: 26px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.1;
}
.credit-hero__unit {
  color: var(--app-muted);
  font-size: var(--dcs-font-md);
}
.credit-hero__approx {
  color: var(--app-faint);
  font-size: var(--dcs-font-sm);
}
.credit-hero__hint {
  margin-top: 4px;
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  line-height: 1.4;
}
.credit-hero__side {
  display: flex;
  flex: 0 0 auto;
}
.credit-hero__cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  justify-content: center;
  min-width: 132px;
  padding: 16px 18px;
  border-left: 1px solid var(--app-rule);
}
.credit-hero__cell-label {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.3;
}
.credit-hero__cell-value {
  color: var(--app-text);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}
.credit-hero__cell-hint {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.3;
}

/* ===== Q8：技术参数折叠 ===== */
.credit-tech {
  border-top: 0;
  border-bottom: 0;
}
.credit-tech__title {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
}
.credit-tech__body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 0 2px 4px;
}
.credit-tech__row {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  font-size: var(--dcs-font-sm);
}
.credit-tech__k {
  color: var(--app-faint);
}
.credit-tech__v {
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.credit-tech__note {
  margin: 0 0 4px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}

/* 手机档：Hero 竖排，三格换行，避免横向挤压 */
@media (max-width: 992px) {
  .credit-hero {
    flex-direction: column;
  }
  .credit-hero__value {
    font-size: 26px;
  }
  .credit-hero__side {
    border-top: 1px solid var(--app-rule);
  }
  .credit-hero__cell {
    flex: 1 1 0;
    min-width: 0;
    padding: 12px 14px;
  }
  .credit-hero__cell:first-child {
    border-left: 0;
  }
}
.plan-card {
  position: relative;
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
  padding: 18px 18px 16px;
  margin-bottom: 16px;
  display: flex;
  flex-direction: column;
  /* 业务反馈批1015b Q3：三卡等高（el-row 列默认等高拉伸，这里接住），按钮经 plan-features:flex:1 贴底 */
  height: calc(100% - 16px);
}
.plan-card.current {
  border-color: var(--app-control);
  background: var(--app-raised);
}
/* step5 P2-5：下架行置灰（仅超管可见——租管列表不含 enabled=0 行） */
.plan-card.off {
  opacity: 0.62;
  filter: grayscale(0.5);
}
.plan-off-tag {
  position: absolute;
  top: 12px;
  right: 12px;
  z-index: 3;
}
.plan-name {
  font-size: 15px;
  font-weight: 600;
}
.plan-price {
  font-size: var(--dcs-kpi-size);
  font-weight: 700;
  margin: 8px 0 10px;
  color: var(--app-text);
}
.plan-per {
  font-size: 12px;
  color: var(--app-faint);
  font-weight: 400;
}
.plan-total {
  /* Q12：整周期总额——中性信息条，介于价格与功能列表之间 */
  background: var(--app-raised);
  color: var(--app-muted);
  border-radius: var(--app-control-radius);
  padding: 4px 10px;
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 8px;
  align-self: flex-start;
}
.plan-features {
  list-style: none;
  margin: 0 0 12px;
  padding: 0;
  flex: 1;
}
.plan-features li {
  font-size: 12px;
  color: var(--app-muted);
  line-height: 1.9;
}
.plan-features li::before {
  content: '·';
  margin-right: 6px;
  color: var(--app-faint);
  font-weight: 700;
}
.plan-buy {
  align-self: flex-start;
}
/* 业务批8 Q4：订阅/赠送/改价按钮组 + 在订数提示 */
.plan-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}
.plan-active-n {
  margin-top: 8px;
  font-size: 11px;
  color: var(--dcs-color-warning);
}
.boost-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}
.edit-alert {
  margin-bottom: 14px;
}
.edit-ro-hint {
  margin-left: 8px;
  font-size: 11px;
  color: var(--app-faint);
}
/* 业务批8 Q2：倍率档位徽章统一走 .ui-pill 四组语义，不再自造蓝色阶（契约 §2.6） */
.rate-star {
  margin-left: 6px;
}
/* 业务批(1015) Q12：厂商分组卡——组头 logo+中文名+模型数；组内行=模型名+倍率徽章+预估 */
.rate-groups {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.rate-group {
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  overflow: hidden;
}
.rate-ghead {
  /* Q12：组头改为可点按钮（折叠开关）——button 归零样式后沿用原视觉 */
  display: flex;
  width: 100%;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  background: var(--app-raised);
  border: none;
  cursor: pointer;
  font: inherit;
  text-align: left;

  &:hover b {
    color: var(--app-text);
  }
  .rate-garrow {
    margin-left: 4px;
    color: var(--app-faint);
    font-size: 12px;
    transition: transform 0.15s;

    &.open {
      transform: rotate(90deg);
    }
  }
  b {
    font-size: 13px;
  }
  .rate-gcount {
    font-size: 12px;
    color: var(--app-faint);
  }
  /* 「含默认」走统一药丸，这里只负责推到行尾 */
  .rate-gdef {
    margin-left: auto;
  }
}
/* Q12：组内改 grid 严格对齐（列头与数据行同模板），右列右对齐 */
.rate-cols,
.rate-grow {
  display: grid;
  grid-template-columns: minmax(0, 1.7fr) 92px minmax(80px, 0.7fr);
  align-items: center;
  column-gap: 10px;
}
/* Q13=1 + Q22=1：拆成四列——模型 / 相对价（给人看）/ 约积分/轮（真扣）/ 来源（自动·手工+改） */
.rate-cols-4,
.rate-grow-4 {
  grid-template-columns: minmax(0, 1.5fr) 76px minmax(112px, 0.8fr) 128px;
}
.rate-cols {
  padding: 6px 12px 2px;
  font-size: 12px;
  color: var(--app-faint);
  border-bottom: 1px solid var(--app-rule);

  .ta-r {
    text-align: right;
  }
}
.rate-gbody {
  padding: 2px 12px 6px;
}
.rate-grow {
  padding: 7px 0;
  border-bottom: 1px solid var(--app-rule);

  &:last-child {
    border-bottom: none;
  }
  .rate-gname {
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 6px;
    overflow: hidden;
  }
  /* 相对价：中等字重+等宽数字——它是给人做比较的，不该比扣分那列更弱 */
  .rate-grel {
    font-size: 13px;
    color: var(--app-text);
    text-align: right;
    font-variant-numeric: tabular-nums;
  }
  .rate-gcost {
    font-size: 12px;
    color: var(--app-muted);
    text-align: right;
    font-variant-numeric: tabular-nums;
  }
  /* 价目表缺行时「—」旁边的小标（2026-11-26 活体实测）：光一个「—」分不清
     是「免费」还是「没价目」，补两个字一眼能看出要去哪里补数据 */
  .rate-gmiss {
    margin-left: 4px;
    font-size: 12px;
    color: var(--el-color-warning-dark-2, #b88230);
  }
  .rate-grel-k {
    display: none;
  }
  .rate-psrc {
    font-size: 12px;
    color: var(--app-faint);
    line-height: 1.4;
  }
  .rate-gsrc {
    display: flex;
    align-items: center;
    justify-content: flex-end;
    gap: 4px;
    font-size: 12px;
    color: var(--app-muted);
  }
  .rate-auto {
    color: var(--app-faint);
  }
  .rate-base {
    background: var(--app-rule);
    color: var(--app-muted);
  }
}
/* 手机档：四列（76+112+128+间距）超 390 容器，模型名列会被压成 0——改为两行卡片式 */
@media (max-width: 640px) {
  .rate-cols-4 {
    display: none;
  }
  .rate-grow-4 {
    grid-template-columns: minmax(0, 1fr) auto;
    grid-template-areas:
      'name cost'
      'rel src';
    row-gap: 3px;
    column-gap: 10px;
  }
  .rate-grow-4 .rate-gname {
    grid-area: name;
    align-self: start;
  }
  .rate-grow-4 .rate-grel {
    grid-area: rel;
    text-align: left;
    font-size: 12px;
    color: var(--app-muted);
  }
  .rate-grow-4 .rate-grel-k {
    display: inline;
    font-size: var(--dcs-font-xs);
    color: var(--app-faint);
  }
  .rate-grow-4 .rate-gcost {
    grid-area: cost;
  }
  .rate-grow-4 .rate-gsrc {
    grid-area: src;
  }
}
.rate-edit-tip {
  font-size: 12px;
  color: var(--app-muted);
  line-height: 1.6;
  padding: 0 8px;
}
/* Q8/Q11：钱包模式引导条 */
.wallet-lead {
  margin: 10px 0 2px;
}
.plan-cur {
  position: absolute;
  top: 12px;
  right: 12px;
}
.ledger-filter {
  display: flex;
  /* step5 P2-2 回修：≤800px 视口四件套挤一行会把重置按钮挤出卡片——允许换行 */
  flex-wrap: wrap;
  row-gap: 8px;
  gap: 8px;
  align-items: center;
}
.ded-num {
  /* 业务批8 Q3：扣分从主色蓝改红——与钱包流水页「支出红/收入绿」统一（此前两页打架） */
  color: var(--dcs-color-danger);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.add-num {
  color: var(--dcs-color-success);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.add-sub {
  font-size: 11px;
  color: var(--app-faint);
  font-weight: 400;
}
.add-none {
  color: var(--app-faint);
}
/* ---- 业务批8 Q4：套餐卡分档样式 ---- */
/* Q3：撤 scale(1.03)——放大让中间卡视觉高出 3%（322/324/346 实测的主因之一）；
   box-sizing:border-box 下加粗边框不增外高，等高不受影响。细线 1px，无投影。 */
.plan-card.hot {
  border: 1px solid var(--app-primary);
  z-index: 2;
}
/* 「最受欢迎」走统一药丸，放在卡片内部右上角，避免骑在卡片上沿被裁 */
.plan-hot-badge {
  position: absolute;
  top: 8px;
  right: 12px;
  white-space: nowrap;
}
/* 档位名统一主文字色：不再用三阶蓝表达档次（契约 §2.6 禁止自造蓝阶） */
.plan-name-0,
.plan-name-1,
.plan-name-2 {
  color: var(--app-text);
}
.plan-who {
  font-size: 12px;
  color: var(--app-muted);
  background: var(--app-raised);
  border-radius: var(--app-control-radius);
  padding: 3px 8px;
  display: inline-block;
  margin-bottom: 8px;
}
.plan-tech {
  font-size: 11px;
  color: var(--app-faint);
  border-top: 1px solid var(--app-rule);
  padding-top: 6px;
  margin-bottom: 10px;
}
/* step5 P2-D5：轮数折算口径的灰字标注 */
.rounds-basis {
  font-size: 11px;
  color: var(--app-faint);
}
/* 加油包窄条：中性容器，颜色只留给药丸与数据 */
.boost-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  border: 1px solid var(--app-rule);
  background: var(--app-raised);
  border-radius: var(--app-card-radius);
  padding: 10px 16px;
}
.boost-main {
  display: flex;
  align-items: baseline;
  gap: 6px;
  white-space: nowrap;
}
.boost-name {
  font-weight: 600;
  color: var(--app-text);
}
.boost-price {
  font-size: 18px;
  font-weight: 700;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.boost-qty {
  font-size: 12px;
  color: var(--app-muted);
}
.boost-desc {
  flex: 1;
  font-size: 12px;
  color: var(--app-muted);
}
/* ---- 业务批8 Q3：流水汇总条（连通 KPI 带，数字不染色） ---- */
.ledger-summary {
  margin: 12px 16px;
}
/* step5 P1-D1：「只看我的」视角下汇总三格隐藏后的指路灰字 */
.ledger-summary-mine {
  margin: 12px 16px;
  font-size: 12px;
  color: var(--app-muted);
}
/* 375：流水表在容器内横滚，父链 min-width:0 防整页溢出 */
.ledger-table-wrap {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
}
.ledger-table-wrap :deep(.el-table) {
  /* 列宽之和：外层容器一处横滚，避免与 el-table 内部滚动条叠加 */
  min-width: 910px;
  /* 只覆盖 EP 表格 CSS 变量，不重写组件（契约 §2.5） */
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: var(--app-surface);
  --el-table-row-hover-bg-color: var(--app-raised);
  --el-table-header-text-color: var(--app-faint);
  --el-table-text-color: var(--app-muted);
}
/* 业务批7 Q4：扣减构成小字 + 分页条 */
.credit-src {
  font-size: 11px;
  color: var(--app-faint);
  font-weight: 400;
  line-height: 1.5;
}
/* 额度三级管控批（Q17=1）：流水三列快照——数字等宽（对账时能竖着扫），历史行统一灰短横 */
.ledger-num {
  font-variant-numeric: tabular-nums;
}
.ledger-dash {
  color: var(--app-faint);
}
.ledger-pager {
  display: flex;
  justify-content: flex-end;
  padding: 0 16px 12px;
}
</style>
