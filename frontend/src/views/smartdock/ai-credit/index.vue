<template>
  <div class="dcs-ops-page credit-page">
    <OperationsPageHeader
      title="套餐与加油包"
      eyebrow="AI 配置与用量"
      subtitle="1 积分 = 1 分钱；扣减顺序：套餐周池 → 加油包 → 钱包余额（需开启自动扣余额）。"
      :metrics="subscriptionKnown ? headerMetrics : []"
    >
      <template #actions>
        <el-button :icon="Refresh" @click="reloadAll">刷新</el-button>
      </template>
    </OperationsPageHeader>

    <el-alert v-if="loadError" class="load-error" type="error" :closable="false" show-icon title="套餐信息加载失败，请稍后重试">
      <template #default>
        <el-button size="small" @click="loadPlans">重试</el-button>
      </template>
    </el-alert>

    <!-- 顶部钱包条：租户钱包余额 + 价格说明 + 去充值 -->
    <el-card shadow="never" class="dcs-ops-table-card wallet-card" v-loading="loading">
      <div class="wallet-bar">
        <div class="wallet-bar__main">
          <span class="wallet-bar__label">租户钱包余额</span>
          <strong class="wallet-bar__value">{{ walletText }}</strong>
          <span class="wallet-bar__hint">购买 / 续费 / 升档 / 加油包均从租户钱包扣款；余额不足请先充值</span>
        </div>
        <div class="wallet-bar__actions">
          <el-button @click="openPriceNote">价格说明</el-button>
          <el-button v-if="canGoRecharge" type="primary" plain @click="goRecharge">去充值</el-button>
        </div>
      </div>
    </el-card>

    <!-- 当前订阅卡：生效中 / 未订阅 / 已到期 -->
    <el-card shadow="never" class="dcs-ops-table-card status-card" v-loading="loading">
      <template #header>
        <div class="card-head">
          <span>当前订阅</span>
          <span class="head-sub">扣减顺序：套餐周池 → 加油包 → 钱包余额（需开启自动扣余额）</span>
        </div>
      </template>

      <el-alert
        v-if="subscriptionKnown && subscriptionState === 'expired'"
        class="expired-alert"
        type="warning"
        :closable="false"
        show-icon
      >
        <template #title>
          {{ expiredAlertText(fallbackEnabled, canSubscribe) }}
        </template>
      </el-alert>

      <div v-if="subscriptionKnown" class="sub-hero">
        <div class="sub-hero__main">
          <div class="sub-hero__title-row">
            <span class="ui-pill" :class="subStatePillClass">{{ subscriptionStateLabel }}</span>
            <strong class="sub-hero__plan">{{ currentPlanName }}</strong>
            <span v-if="subscriptionState === 'active'" class="sub-hero__due">到期日 {{ shortDate(summary.endTime) }}</span>
          </div>
          <div class="sub-hero__hint">
            <template v-if="subscriptionState === 'active'">
              下次恢复 {{ nextWeekStartText }}（从订阅开始每 7 天）；本周已用 {{ fmt(summary.weeklyUsed) }} 积分
            </template>
            <template v-else-if="subscriptionState === 'expired'">
              {{ expiredHeroHint(fallbackEnabled, canSubscribe) }}
            </template>
            <template v-else> 当前按钱包余额计费，积分池不动；订阅套餐后对话先扣套餐积分 </template>
          </div>
        </div>
        <div class="sub-hero__stats">
          <div class="sub-stat">
            <span class="sub-stat__label">每周剩余</span>
            <strong class="sub-stat__value">{{ summary.subscribed ? fmt(weeklyLeft) : '--' }}</strong>
            <span class="sub-stat__hint">{{ summary.subscribed ? `/ ${fmt(summary.weeklyCap)} 积分` : '订阅后生效' }}</span>
          </div>
          <div class="sub-stat">
            <span class="sub-stat__label">5h 窗口</span>
            <strong class="sub-stat__value">{{ summary.subscribed ? fmt(windowLeft) : '--' }}</strong>
            <span class="sub-stat__hint">{{
              summary.subscribed ? `/ ${fmt(summary.windowCap)} 积分（${summary.windowHours} 小时）` : `${summary.windowHours} 小时窗口`
            }}</span>
          </div>
          <div class="sub-stat">
            <span class="sub-stat__label">整周期总量</span>
            <strong class="sub-stat__value">{{ summary.subscribed && summary.totalQuota > 0 ? fmt(totalRemaining) : '--' }}</strong>
            <span class="sub-stat__hint">{{ summary.subscribed && summary.totalQuota > 0 ? `/ ${fmt(summary.totalQuota)} 积分` : '按周发放' }}</span>
          </div>
          <div class="sub-stat">
            <span class="sub-stat__label">加油包余额</span>
            <strong class="sub-stat__value">{{ summary.subscribed ? fmt(summary.tankBalance) : '已冻结' }}</strong>
            <span class="sub-stat__hint">{{ summary.subscribed ? '一次性 · 12 个月有效 · 不受窗口限制' : '12 个月有效 · 无套餐时冻结' }}</span>
          </div>
        </div>
      </div>

      <div v-if="!summary.subscribed" class="sub-freeze-hint">
        加油包自购买起 12 个月有效，过期未用失效；当前没有生效套餐，未过期部分暂时冻结，续费后恢复。
      </div>
      <div v-if="quotaHint" class="sub-freeze-hint sub-quota-hint">{{ quotaHint }}</div>
      <div v-if="!canSubscribe" class="no-buy-hint">当前账号没有购买或续费套餐的权限，如需开通、续费或购买加油包请联系管理员。</div>
      <div v-if="priceNote" class="sub-note-line">
        当前最低生效倍率 <b>{{ formatMultiplier(priceNote.minEffectiveMultiplier) }}</b>
        <template v-if="priceNote.lastAdjustedAt"> · 最近调整 {{ shortDate(priceNote.lastAdjustedAt) }}</template>
      </div>
    </el-card>

    <!-- 订阅套餐卡（租户管理员只看在售；超管可见已下架标记） -->
    <el-card shadow="never" class="dcs-ops-table-card" v-loading="loading">
      <template #header>
        <div class="card-head">
          <span>订阅套餐</span>
          <span class="head-sub">订阅后立即生效；到期即停，同档续费顺延（保留原周池起算日）</span>
        </div>
      </template>
      <el-empty v-if="!loading && visibleSubscribePlans.length === 0" description="暂未开放在售套餐" :image-size="72" />
      <el-row v-else :gutter="16">
        <el-col v-for="(p, idx) in visibleSubscribePlans" :key="p.planCode" :xs="24" :sm="12" :md="8">
          <div class="plan-card" :class="{ current: isCurrentPlan(p), hot: p.planCode === recommendedPlanCode, off: p.enabled === '0' }">
            <span v-if="p.planCode === recommendedPlanCode" class="ui-pill ui-pill--warn plan-hot-badge">最受欢迎</span>
            <span v-if="p.enabled === '0'" class="ui-pill ui-pill--muted plan-off-tag">已下架{{ isPlatformAdmin ? ' · 仅超管可见' : ' · 当前订阅' }}</span>
            <div class="plan-name" :class="`plan-name-${idx}`">{{ p.planName }}</div>
            <div class="plan-price">
              ¥{{ formatMoney(p.priceYuan) }}<span class="plan-per"> / {{ p.durationWeeks }} 周</span>
            </div>
            <div class="plan-total">一期积分 {{ fmt(planTotalCredits(p)) }} 积分</div>
            <div v-if="p.description" class="plan-who">{{ p.description }}</div>
            <ul class="plan-features">
              <li>每周上限 {{ fmt(p.weeklyCredits) }} 积分</li>
              <li>5h 窗口 {{ fmt(p.windowCredits) }} 积分</li>
              <li>
                <span class="ui-pill ui-pill--muted">{{ planDiscountLabel(Number(p.priceYuan), planTotalCredits(p)) }}</span>
                <span class="rounds-basis"> 按量折扣（按整期价 ÷ 一期积分折算）</span>
              </li>
            </ul>
            <div class="plan-tech">突发用量保护：{{ p.windowHours }} 小时窗口上限 {{ fmt(p.windowCredits) }} 积分</div>
            <div class="plan-actions">
              <el-button
                v-show="!isCurrentPlan(p) && !canUpgrade(p) && !summary.subscribed"
                v-hasPermi="['smartdock:aicredit:subscribe']"
                class="plan-buy"
                :type="p.planCode === recommendedPlanCode ? 'primary' : 'default'"
                :plain="p.planCode !== recommendedPlanCode"
                :disabled="p.enabled === '0'"
                @click="openBuyDialog(p, 'buy')"
              >
                {{ p.enabled === '0' ? '已下架' : `购买 · 扣钱包 ¥${formatMoney(p.priceYuan)}` }}
              </el-button>
              <el-button
                v-show="isCurrentPlan(p)"
                v-hasPermi="['smartdock:aicredit:subscribe']"
                class="plan-buy"
                type="success"
                :disabled="p.enabled === '0'"
                @click="openBuyDialog(p, 'renew')"
              >
                {{ p.enabled === '0' ? '已下架' : `续费 · 扣钱包 ¥${formatMoney(p.priceYuan)}` }}
              </el-button>
              <el-button
                v-if="canUpgrade(p)"
                v-hasPermi="['smartdock:aicredit:subscribe']"
                size="small"
                text
                type="warning"
                @click="openBuyDialog(p, 'upgrade')"
                >升档补差价</el-button
              >
              <span v-if="isCurrentPlan(p)" class="ui-pill ui-pill--pos plan-cur">当前订阅</span>
            </div>
          </div>
        </el-col>
      </el-row>
    </el-card>

    <!-- 加油包卡（一次性、不受窗口限制） -->
    <el-card shadow="never" class="dcs-ops-table-card" v-loading="loading">
      <template #header>
        <div class="card-head">
          <span>加油包</span>
          <span class="head-sub">一次性积分，不受周池与 5h 窗口限制；自购买起 12 个月有效，过期未用失效</span>
        </div>
      </template>
      <el-alert
        v-if="!summary.subscribed"
        class="boost-alert"
        type="info"
        :closable="false"
        show-icon
        title="加油包自购买起 12 个月有效，过期未用失效；无套餐期间需套餐生效后可用（未过期部分暂时冻结，续费后恢复）"
      />
      <el-empty v-if="!loading && visibleBoostPlans.length === 0" description="暂无可购买的加油包" :image-size="72" />
      <el-row v-else :gutter="16">
        <el-col v-for="p in visibleBoostPlans" :key="p.planCode" :xs="24" :sm="8">
          <div class="boost-card" :class="{ off: p.enabled === '0' }">
            <div class="boost-card__head">
              <strong class="boost-name">{{ p.planName }}</strong>
              <span v-if="p.enabled === '0'" class="ui-pill ui-pill--muted">已下架</span>
            </div>
            <div class="boost-price">¥{{ formatMoney(p.priceYuan) }}</div>
            <div class="boost-qty">{{ fmt(p.weeklyCredits) }} 积分 · 一次性 · 不受窗口限制</div>
            <div class="boost-desc">{{ p.description || '积分一次性到账，不受周池与窗口限制；自购买起 12 个月有效，过期未用失效；无套餐期间冻结，续费后恢复未过期部分' }}</div>
            <div class="boost-actions">
              <el-button
                v-hasPermi="['smartdock:aicredit:subscribe']"
                type="warning"
                plain
                :disabled="p.enabled === '0'"
                @click="openBuyDialog(p, 'boost')"
              >
                {{ p.enabled === '0' ? '已下架' : `购买 · 扣钱包 ¥${formatMoney(p.priceYuan)}` }}
              </el-button>
            </div>
          </div>
        </el-col>
      </el-row>
    </el-card>

    <!-- 积分流水（保留原有筛选 / 导出 / 按人筛选 / 权限控制） -->
    <el-card shadow="never" class="dcs-ops-table-card">
      <template #header>
        <div class="card-head">
          <span
            >积分流水<span class="head-sub" style="margin-left: 8px">共 {{ fmt(ledgerTotal) }} 条</span></span
          >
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
            <el-button :icon="Download" @click="exportLedger">导出 Excel</el-button>
          </div>
        </div>
      </template>
      <el-alert v-if="ledgerError" class="load-error" type="error" :closable="false" show-icon title="积分流水加载失败，请稍后重试">
        <template #default>
          <el-button size="small" @click="loadLedger">重试</el-button>
        </template>
      </el-alert>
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
                <span v-if="row.bizType === 'DEDUCT'" class="ded-num">-{{ fmt(row.credits) }}</span>
                <span v-else-if="row.bizType === 'SUBSCRIBE' && subscribeAmountOf(row)" class="add-num">
                  +{{ fmt(subscribeAmountOf(row)!.perWeek) }}<span class="add-sub"> ×{{ subscribeAmountOf(row)!.weeks }}周</span>
                </span>
                <span v-else-if="row.credits > 0" class="add-num">+{{ fmt(row.credits) }}</span>
                <span v-else class="add-none">—</span>
              </div>
              <div v-if="row.bizType === 'DEDUCT' && row.credits > 0" class="credit-src">
                {{ row.tankCredits > 0 ? `周池 ${fmt(row.weeklyCredits)} · 加油包 ${fmt(row.tankCredits)}` : `周池 ${fmt(row.weeklyCredits)}` }}
              </div>
            </template>
          </el-table-column>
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

    <!-- 购买确认弹窗 -->
    <el-dialog v-model="buyDialog.visible" :title="buyDialogTitle" width="min(580px, 94vw)" append-to-body>
      <div v-if="buyPlan" class="buy-dialog">
        <div class="buy-summary">
          <strong class="buy-plan-name">{{ buyPlan.planName }}</strong>
          <span class="buy-period">{{ buyPlan.kind === 'BOOST' ? '一次性' : `${buyPlan.durationWeeks} 周` }}</span>
        </div>
        <div class="buy-rows">
          <div class="buy-row">
            <span>整期价</span>
            <span>¥{{ formatMoney(buyPlan.priceYuan) }}</span>
          </div>
          <div class="buy-row">
            <span>一期积分</span>
            <span>{{ fmt(buyPlan.kind === 'BOOST' ? buyPlan.weeklyCredits : planTotalCredits(buyPlan)) }} 积分</span>
          </div>
          <div v-if="buyPlan.kind === 'SUBSCRIBE'" class="buy-row">
            <span>每周上限</span>
            <span>{{ fmt(buyPlan.weeklyCredits) }} 积分</span>
          </div>
          <div v-else class="buy-row">
            <span>积分量</span>
            <span>{{ fmt(buyPlan.weeklyCredits) }} 积分（一次性 · 不受窗口限制）</span>
          </div>
          <div class="buy-row">
            <span>扣款方式</span>
            <span>{{ buyDialog.mode === 'upgrade' ? '租户钱包（按剩余周期补差价）' : '租户钱包' }}</span>
          </div>
          <div class="buy-row">
            <span>当前余额</span>
            <span>{{ walletText }}</span>
          </div>
          <div class="buy-row buy-row--strong">
            <span>扣后余额</span>
            <template v-if="buyAfterBalance != null">
              <span v-if="buyAfterBalance < 0" class="buy-short">余额不足（还差 ¥{{ formatMoney(-buyAfterBalance) }}）</span>
              <span v-else>¥{{ formatMoney(buyAfterBalance) }}</span>
            </template>
            <span v-else>按实际差价扣除</span>
          </div>
        </div>
        <div v-if="buyDialog.mode === 'boost' && !summary.subscribed" class="buy-warn">
          当前没有生效套餐：加油包自购买起 12 个月有效，过期未用失效；未过期部分暂时冻结，续费后恢复。
        </div>
        <div class="buy-rules">
          规则：到期即停；同档续费顺延（保留原周池起算日）；加油包自购买起 12 个月有效，过期未用失效；无套餐期间冻结，续费后恢复未过期部分；套餐周额度每 7 天清零；套餐积分按消费时生效倍率扣，不锁购买时倍率。
        </div>
      </div>
      <template #footer>
        <el-button @click="buyDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="buyDialog.submitting" @click="confirmBuy">{{ buyConfirmText }}</el-button>
      </template>
    </el-dialog>

    <!-- 价格说明弹窗（仅「知道了」） -->
    <el-dialog v-model="priceNoteVisible" title="价格说明" width="min(720px, 94vw)" append-to-body :show-close="false">
      <div v-loading="priceNoteLoading" class="price-note">
        <div class="pn-sub">平台统一设置，展示当前生效倍率与规则</div>
        <el-alert v-if="priceNoteError" type="error" :closable="false" show-icon title="价格说明加载失败，请稍后重试">
          <template #default>
            <el-button size="small" @click="loadPriceNote">重试</el-button>
          </template>
        </el-alert>
        <template v-else-if="priceNote">
          <div class="pn-stats">
            <div class="pn-stat">
              <span class="pn-stat__label">当前默认倍率</span>
              <strong class="pn-stat__value">{{ formatMultiplier(priceNote.defaultMultiplier) }}</strong>
            </div>
            <div class="pn-stat">
              <span class="pn-stat__label">当前最低生效倍率</span>
              <strong class="pn-stat__value">{{ formatMultiplier(priceNote.minEffectiveMultiplier) }}</strong>
            </div>
            <div class="pn-stat">
              <span class="pn-stat__label">当前最高生效倍率</span>
              <strong class="pn-stat__value">{{ formatMultiplier(priceNote.maxEffectiveMultiplier) }}</strong>
            </div>
            <div class="pn-stat pn-stat--wide">
              <span class="pn-stat__label">最近调整</span>
              <strong class="pn-stat__value">{{ priceNote.lastAdjustedAt ? formatDateTime(priceNote.lastAdjustedAt) : '暂无调整' }}</strong>
              <span v-if="priceNote.lastReason" class="pn-stat__hint">{{ priceNote.lastReason }}</span>
            </div>
          </div>

          <div v-if="hasPriceChangeNotice" class="pn-notice">调价通知：{{ priceChangeNoticeText }}</div>

          <div class="pn-table">
            <div class="pn-row pn-row--head">
              <span>厂商 / 模型</span>
              <span>生效倍率</span>
              <span>说明</span>
            </div>
            <div v-for="row in priceNoteRows" :key="row.key" class="pn-row">
              <span class="pn-scope">{{ row.scope }}</span>
              <span class="pn-value">{{ formatMultiplier(row.multiplier) }}</span>
              <span class="pn-desc">{{ row.desc }}</span>
            </div>
          </div>

          <ul class="pn-rules">
            <li v-for="(rule, i) in displayRules" :key="i">{{ rule }}</li>
          </ul>
        </template>
        <div v-else-if="!priceNoteLoading" class="ui-empty">
          <p class="ui-empty__title">暂无价格说明</p>
        </div>
      </div>
      <template #footer>
        <el-button type="primary" @click="priceNoteVisible = false">知道了</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
/** 客户页纯函数（可单测）：一期积分 / 按量折扣 / 金额与倍率格式 / 扣后余额 / 订阅状态 / 规则过滤 */
export interface PlanCreditLike {
  totalCredits?: number | null;
  weeklyCredits: number;
  durationWeeks: number;
}

/** 一期积分：显式 totalCredits 优先，否则 每周 × 周数 */
export function planTotalCredits(plan: PlanCreditLike): number {
  const explicit = Number(plan.totalCredits);
  if (Number.isFinite(explicit) && explicit > 0) return explicit;
  return Number(plan.weeklyCredits || 0) * Number(plan.durationWeeks || 0);
}

/** 按量折扣：priceYuan × 100 ÷ totalCredits 得折扣比例；1.00 及以上显示「按量原价」，否则写「9.1 折（91%）」 */
export function planDiscountLabel(priceYuan: number, totalCredits: number): string {
  const price = Number(priceYuan);
  const credits = Number(totalCredits);
  if (!Number.isFinite(price) || !Number.isFinite(credits) || price < 0 || credits <= 0) return '--';
  const ratio = (price * 100) / credits;
  const percent = Math.round(ratio * 100);
  if (percent >= 100) return '按量原价';
  const zhe = (ratio * 10).toFixed(1).replace(/\.0$/, '');
  return `${zhe} 折（${percent}%）`;
}

/** 金额格式：固定两位小数；空值显示 -- 不编 0 */
export function formatMoney(n?: number | string | null): string {
  if (n === null || n === undefined) return '--';
  const num = Number(n);
  if (!Number.isFinite(num)) return '--';
  return num.toFixed(2);
}

/** 倍率格式：两位小数；空值显示 -- */
export function formatMultiplier(n?: number | string | null): string {
  if (n === null || n === undefined) return '--';
  const num = Number(n);
  if (!Number.isFinite(num)) return '--';
  return num.toFixed(2);
}

/** 扣后余额：余额未知返回 null；按分收敛浮点误差 */
export function walletAfterBalance(balance: number | null | undefined, amount: number): number | null {
  if (balance === null || balance === undefined) return null;
  const b = Number(balance);
  const a = Number(amount);
  if (!Number.isFinite(b) || !Number.isFinite(a)) return null;
  return Math.round((b - a) * 100) / 100;
}

export type SubscriptionState = 'active' | 'expired' | 'none';

/** 当前订阅三态：生效中 / 已到期 / 未订阅 */
export function resolveSubscriptionState(subscribed: boolean, expiredFlag?: boolean | null, endTime?: string | null): SubscriptionState {
  if (subscribed) return 'active';
  if (expiredFlag === true) return 'expired';
  if (typeof endTime === 'string' && endTime.trim().length > 0) return 'expired';
  return 'none';
}

/**
 * 额度用尽提示（Q1）：周池 / 5h 窗口用完，与「套餐到期」分开写。
 * 只说明额度状态与可选出口，不默认转钱包——是否扣钱包由「自动扣余额」开关决定。
 */
export function quotaExhaustedHint(
  weeklyUsed: number,
  weeklyCap: number,
  windowUsed: number,
  windowCap: number,
  fallbackEnabled: boolean
): string {
  const parts: string[] = [];
  if (Number(weeklyCap) > 0 && Number(weeklyUsed) >= Number(weeklyCap)) parts.push('本周周池已用完（每 7 天恢复）');
  if (Number(windowCap) > 0 && Number(windowUsed) >= Number(windowCap)) parts.push('5h 窗口额度已用完（窗口会滑动回补）');
  if (parts.length === 0) return '';
  const tail = fallbackEnabled
    ? '加油包不受窗口限制，有余额可继续使用；已开启「自动扣余额」，加油包也不够时从钱包余额扣费。'
    : '加油包不受窗口限制，有余额可继续使用；未开启「自动扣余额」时，用完会暂停到下次恢复。';
  return `${parts.join('；')}。这是额度用完，不是套餐到期。${tail}`;
}

/**
 * Q7-1（D06）：扣费方式三态 + 自动扣余额开/关。
 * 到期且未开自动扣余额时真实状态是「已暂停」，不能宣称按钱包扣费；已开启则仍按钱包余额计费。
 */
export function billingModeView(state: SubscriptionState, fallbackEnabled: boolean, canBuy = true): { value: string; hint: string } {
  if (state === 'active') {
    return fallbackEnabled
      ? { value: '套餐 + 余额', hint: '套餐用完自动扣余额（已开启）' }
      : { value: '套餐积分', hint: '套餐用完暂停，不扣余额（未开启自动扣余额）' };
  }
  if (state === 'expired') {
    return fallbackEnabled
      ? { value: '钱包余额', hint: '按实际用量扣钱包（元）' }
      : { value: '已暂停', hint: canBuy ? '未开启自动扣余额，续费或购买套餐后恢复' : '未开启自动扣余额，请联系管理员' };
  }
  return { value: '钱包余额', hint: '按实际用量扣钱包（元）' };
}

/** 到期后只给当前账号可以执行的恢复方式。 */
export function expiredAlertText(fallbackEnabled: boolean, canBuy = true): string {
  if (fallbackEnabled) return '套餐已到期，已开启「自动扣余额」，继续对话按钱包余额计费。';
  return canBuy ? '套餐已到期，AI 调用已暂停。续费或购买新套餐后可恢复。' : '套餐已到期，AI 调用已暂停。请联系管理员。';
}

export function expiredHeroHint(fallbackEnabled: boolean, canBuy = true): string {
  if (fallbackEnabled) return '继续对话按钱包余额计费。';
  return canBuy ? '续费或购买新套餐后恢复。' : '如需恢复，请联系管理员。';
}

export function subscriptionMetricHint(state: SubscriptionState, fallbackEnabled: boolean, canBuy = true): string {
  if (state === 'expired') return expiredHeroHint(fallbackEnabled, canBuy);
  return state === 'active' ? '' : '助手对话按钱包余额计费';
}

/** 日期时间展示：yyyy-MM-dd HH:mm */
export function formatDateTime(value?: string | null): string {
  if (!value) return '--';
  const text = String(value).trim().replace('T', ' ');
  if (!text) return '--';
  return text.length >= 16 ? text.slice(0, 16) : text;
}

// 客户页过滤内部口径词（unicode 转义，避免平台配置字样出现在客户页源码）
const BLOCKED_CUSTOMER_RULE_WORDS = ['\u6210\u672c', '\u5229\u6da6'];
const DEFAULT_CUSTOMER_RULES = [
  '1 积分 = ¥0.01（1 分钱）',
  '积分价按当前生效倍率折算，客户只需要看生效倍率',
  '套餐折扣与倍率无关；套餐积分按消费时生效倍率扣，不锁购买时倍率',
  '套餐到期即停止套餐积分，续费后恢复；如已自行开启「自动扣余额」，继续对话按钱包余额计费',
  '加油包自购买起 12 个月有效，过期未用失效；无套餐期间冻结，续费后恢复未过期部分；套餐周额度每 7 天清零'
];

/** 客户侧规则小字：过滤内部口径词；后端未给规则时用默认规则兜底 */
export function customerSafeRules(rules?: Array<string | null | undefined> | null): string[] {
  const safe = (rules || []).filter(
    (r): r is string => typeof r === 'string' && r.trim().length > 0 && !BLOCKED_CUSTOMER_RULE_WORDS.some((w) => r.includes(w))
  );
  if (safe.length === 0) return [...DEFAULT_CUSTOMER_RULES];
  if (!safe.some((r) => r.includes('1 积分'))) return ['1 积分 = ¥0.01（1 分钱）', ...safe];
  return safe;
}

/** 文本是否含内部口径词（客户页对调价摘要 / 原因做兜底过滤） */
export function customerTextBlocked(text?: string | null): boolean {
  return !!text && BLOCKED_CUSTOMER_RULE_WORDS.some((w) => String(text).includes(w));
}
</script>

<script setup lang="ts">
import { Refresh, Download } from '@element-plus/icons-vue';
import {
  getCreditPlans,
  getPriceNote,
  subscribeCreditPlan,
  boostCreditPlan,
  changeCreditPlan,
  listCreditLedger,
  listLedgerUsers,
  type CreditPlanVO,
  type CreditSummaryVO,
  type CreditLedgerVO,
  type PriceNoteVO,
  type PriceNoteChangeVO,
  type PriceNoteProviderMultiplierVO
} from '@/api/smartdock/ai-credit';
import { checkPermi } from '@/utils/permission';
import { useUserStore } from '@/store/modules/user';

defineOptions({ name: 'AiCredit' });

const router = useRouter();
const { proxy } = getCurrentInstance() as ComponentInternalInstance;
const userStore = useUserStore();
/** 平台管理员线索（决定是否可见已下架套餐；真正拦截在后端） */
const isPlatformAdmin = computed(
  () => String(userStore.userId ?? '') === '1' || (userStore.roles || []).includes('superadmin') || (userStore.permissions || []).includes('*:*:*')
);

const loading = ref(false);
const loadError = ref(false);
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
const walletBalance = ref<number | null>(null);
const subscriptionExpired = ref(false);
const subscriptionKnown = ref(false);
/** 自动扣余额开关状态（/plans 下发，决定套餐用完是否继续扣钱包） */
const fallbackEnabled = ref(false);

const priceNote = ref<PriceNoteVO | null>(null);
const priceNoteVisible = ref(false);
const priceNoteLoading = ref(false);
const priceNoteError = ref(false);

const ledgerLoading = ref(false);
const ledgerError = ref(false);
const ledgerRows = ref<CreditLedgerVO[]>([]);
const ledgerBiz = ref('');
const ledgerRange = ref<[string, string] | null>(null);
const ledgerTotal = ref(0);
const ledgerPage = reactive({ pageNum: 1, pageSize: 20 });
const ledgerView = ref<'tenant' | 'mine'>('tenant');
const ledgerUserId = ref<number | null>(null);
const ledgerUsers = ref<Array<{ userId: number; nickName: string }>>([]);

type BuyMode = 'buy' | 'renew' | 'upgrade' | 'boost';
const buyDialog = reactive({
  visible: false,
  mode: 'buy' as BuyMode,
  planCode: '',
  submitting: false
});

const walletText = computed(() => (walletBalance.value == null ? '--' : `¥${formatMoney(walletBalance.value)}`));
const subscriptionState = computed(() => resolveSubscriptionState(summary.value.subscribed, subscriptionExpired.value, summary.value.endTime));
const subscriptionStateLabel = computed(() =>
  subscriptionState.value === 'active' ? '生效中' : subscriptionState.value === 'expired' ? '已到期' : '未订阅'
);
const subStatePillClass = computed(() =>
  subscriptionState.value === 'active' ? 'ui-pill--pos' : subscriptionState.value === 'expired' ? 'ui-pill--warn' : 'ui-pill--muted'
);
const currentPlanName = computed(() => {
  if (subscriptionState.value === 'active') return summary.value.planName || '已订阅';
  if (subscriptionState.value === 'expired') return '套餐已到期';
  return '未订阅';
});
const canGoRecharge = computed(() =>
  checkPermi(['smartdock:wallet:list', 'smartdock:wallet:recharge', 'smartdock:wallet-ledger:list', 'smartdock:payment-order:list'])
);
const canSubscribe = computed(() => checkPermi(['smartdock:aicredit:subscribe']));

const subscribePlans = computed(() => plans.value.filter((p) => p.kind === 'SUBSCRIBE'));
const visibleSubscribePlans = computed(() =>
  isPlatformAdmin.value
    ? subscribePlans.value
    : subscribePlans.value.filter(
        (p) => p.enabled !== '0' || (summary.value.subscribed && summary.value.planCode === p.planCode)
      )
);
const boostPlans = computed(() => plans.value.filter((p) => p.kind === 'BOOST'));
const visibleBoostPlans = computed(() => (isPlatformAdmin.value ? boostPlans.value : boostPlans.value.filter((p) => p.enabled !== '0')));
/** 中间档「最受欢迎」锚定（三档及以上时生效） */
const recommendedPlanCode = computed(() => {
  const sorted = [...visibleSubscribePlans.value].filter((p) => p.enabled !== '0').sort((a, b) => Number(a.priceYuan) - Number(b.priceYuan));
  return sorted.length >= 3 ? (sorted[Math.floor(sorted.length / 2)]?.planCode ?? null) : null;
});

const isCurrentPlan = (p: CreditPlanVO) => summary.value.subscribed && summary.value.planCode === p.planCode;
/** 每周单价（与后端 changePlan 口径一致：缺失周期按 12 周、四舍五入 4 位） */
const planWeeklyPrice = (p: CreditPlanVO) => {
  const weeks = Number(p.durationWeeks) > 0 ? Number(p.durationWeeks) : 12;
  return Math.round((Number(p.priceYuan) / weeks) * 10000) / 10000;
};
/** 已订阅且目标档每周单价更高且在售 → 可升档补差价（跨周期旧档也能按每周价比较） */
const canUpgrade = (p: CreditPlanVO) => {
  const cur = plans.value.find((x) => x.planCode === summary.value.planCode);
  return (
    summary.value.subscribed &&
    p.kind === 'SUBSCRIBE' &&
    p.enabled !== '0' &&
    p.planCode !== summary.value.planCode &&
    !!cur &&
    planWeeklyPrice(p) > planWeeklyPrice(cur)
  );
};

const weeklyLeft = computed(() => Math.max(0, summary.value.weeklyCap - summary.value.weeklyUsed));
const windowLeft = computed(() => Math.max(0, summary.value.windowCap - summary.value.windowUsed));
const totalRemaining = computed(() => Math.max(0, (summary.value.totalQuota || 0) - (summary.value.termUsed || 0)));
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

/** Q1：额度用尽提示（周池 / 5h 窗口），与「套餐到期」分开显示 */
const quotaHint = computed(() =>
  summary.value.subscribed
    ? quotaExhaustedHint(summary.value.weeklyUsed, summary.value.weeklyCap, summary.value.windowUsed, summary.value.windowCap, fallbackEnabled.value)
    : ''
);

const headerMetrics = computed(() => {
  const mode = billingModeView(subscriptionState.value, fallbackEnabled.value, canSubscribe.value);
  return [
    {
      label: '订阅状态',
      value: subscriptionState.value === 'active' ? summary.value.planName || '已订阅' : subscriptionStateLabel.value,
      hint:
        subscriptionState.value === 'active'
          ? `有效期至 ${shortDate(summary.value.endTime)}`
          : subscriptionMetricHint(subscriptionState.value, fallbackEnabled.value, canSubscribe.value),
      tone: (subscriptionState.value === 'active' ? 'success' : subscriptionState.value === 'expired' ? 'warning' : 'neutral') as
        | 'success'
        | 'warning'
        | 'neutral'
    },
    {
      label: '扣费方式',
      value: mode.value,
      hint: mode.hint,
      tone: (subscriptionState.value === 'expired' && !fallbackEnabled.value
        ? 'warning'
        : subscriptionState.value === 'active'
          ? 'primary'
          : 'neutral') as 'primary' | 'neutral' | 'warning'
    }
  ];
});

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
const pillOf = (tone?: string): string =>
  tone === 'success' ? 'ui-pill--pos' : tone === 'warning' ? 'ui-pill--warn' : tone === 'danger' ? 'ui-pill--neg' : 'ui-pill--muted';

const loadPlans = async () => {
  loading.value = true;
  loadError.value = false;
  try {
    const res: any = await getCreditPlans();
    const d = res?.data || {};
    plans.value = d.plans || [];
    if (d.summary) summary.value = d.summary;
    walletBalance.value = d.walletBalance == null ? null : Number(d.walletBalance);
    subscriptionExpired.value = d.subscriptionExpired === true;
    fallbackEnabled.value = d.walletFallbackEnabled === true;
    // 接口尚未返回订阅状态时，不能把初始值当作「从未订阅」。
    subscriptionKnown.value =
      typeof d.summary?.subscribed === 'boolean' && (d.summary.subscribed || typeof d.subscriptionExpired === 'boolean' || !!d.summary.endTime);
  } catch {
    subscriptionKnown.value = false;
    loadError.value = true;
  } finally {
    loading.value = false;
  }
};

const loadPriceNote = async () => {
  priceNoteLoading.value = true;
  priceNoteError.value = false;
  try {
    const res: any = await getPriceNote();
    const d = res?.data;
    if (d) {
      priceNote.value = d;
    } else {
      priceNoteError.value = true;
    }
  } catch {
    priceNoteError.value = true;
  } finally {
    priceNoteLoading.value = false;
  }
};

const openPriceNote = () => {
  priceNoteVisible.value = true;
  void loadPriceNote();
};

const changeTimeOf = (c: PriceNoteChangeVO) => c.time || '';
const changeSummaryOf = (c: PriceNoteChangeVO) => c.summary || '';
const providerLabelOf = (p: PriceNoteProviderMultiplierVO) => p.label || '';

const priceChangeNoticeText = computed(() => {
  const note = priceNote.value;
  if (!note) return '';
  const latest = (note.recentChanges || []).find((c) => changeSummaryOf(c) || changeTimeOf(c));
  if (latest) {
    const time = formatDateTime(changeTimeOf(latest));
    const rawSummary = changeSummaryOf(latest);
    const summary = rawSummary && !customerTextBlocked(rawSummary) ? rawSummary : '平台调整了 AI 模型积分价格';
    return `${time !== '--' ? `${time} ` : ''}${summary}`;
  }
  if (note.lastAdjustedAt) {
    const safeReason = note.lastReason && !customerTextBlocked(note.lastReason) ? `（${note.lastReason}）` : '';
    return `${formatDateTime(note.lastAdjustedAt)} 起平台调整了 AI 模型积分价格${safeReason}`;
  }
  return '';
});
const hasPriceChangeNotice = computed(() => priceChangeNoticeText.value.length > 0);

interface PriceNoteRow {
  key: string;
  scope: string;
  multiplier: number | null;
  desc: string;
}
const priceNoteRows = computed<PriceNoteRow[]>(() => {
  const note = priceNote.value;
  if (!note) return [];
  const rows: PriceNoteRow[] = [];
  for (const p of note.providerMultipliers || []) {
    const label = providerLabelOf(p);
    rows.push({
      key: `p:${p.provider}`,
      scope: label ? `${p.provider}（${label}）` : p.provider,
      multiplier: p.multiplier,
      desc: '厂商倍率'
    });
  }
  for (const m of note.modelOverrides || []) {
    rows.push({
      key: `m:${m.provider}:${m.modelName}`,
      scope: `${m.provider} · ${m.modelName}`,
      multiplier: m.multiplier,
      desc: '模型覆盖'
    });
  }
  rows.push({ key: 'default', scope: '其余模型', multiplier: note.defaultMultiplier, desc: '继承默认倍率' });
  return rows;
});
const displayRules = computed(() => customerSafeRules(priceNote.value?.rules));

const buyPlan = computed<CreditPlanVO | null>(() => {
  if (!buyDialog.planCode) return null;
  return plans.value.find((p) => p.planCode === buyDialog.planCode) || null;
});
const buyDialogTitle = computed(() => {
  const p = buyPlan.value;
  const prefix = buyDialog.mode === 'renew' ? '续费' : buyDialog.mode === 'upgrade' ? '升档' : buyDialog.mode === 'boost' ? '购买加油包' : '购买';
  return p ? `${prefix} · ${p.planName}` : prefix;
});
const buyAfterBalance = computed<number | null>(() => {
  const p = buyPlan.value;
  if (!p || buyDialog.mode === 'upgrade') return null;
  return walletAfterBalance(walletBalance.value, Number(p.priceYuan));
});
const buyConfirmText = computed(() => {
  const p = buyPlan.value;
  if (!p) return '确认';
  if (buyDialog.mode === 'upgrade') return '确认升档（补差价）';
  return `确认用钱包余额支付 ¥${formatMoney(p.priceYuan)}`;
});

const openBuyDialog = (p: CreditPlanVO, mode: BuyMode) => {
  if (p.enabled === '0') return;
  buyDialog.mode = mode;
  buyDialog.planCode = p.planCode;
  buyDialog.visible = true;
};

const confirmBuy = async () => {
  const p = buyPlan.value;
  if (!p || buyDialog.submitting) return;
  buyDialog.submitting = true;
  try {
    if (buyDialog.mode === 'upgrade') {
      await changeCreditPlan(p.planCode, false);
      ElMessage.success(`已升档到 ${p.planName}`);
    } else if (buyDialog.mode === 'boost') {
      await boostCreditPlan(p.planCode, false);
      ElMessage.success('加油包已到账（钱包已扣款）');
    } else if (buyDialog.mode === 'renew') {
      await subscribeCreditPlan(p.planCode, false);
      ElMessage.success(`已续费 ${p.planName}（钱包已扣款）`);
    } else {
      await subscribeCreditPlan(p.planCode, false);
      ElMessage.success(`已订阅 ${p.planName}（钱包已扣款）`);
    }
    buyDialog.visible = false;
    reloadAll();
  } catch {
    /* 请求封装已弹出错误提示；保留弹窗便于重试 */
  } finally {
    buyDialog.submitting = false;
  }
};

const goRecharge = () => {
  router.push('/tenant/account-billing');
};

const loadLedger = async () => {
  ledgerLoading.value = true;
  ledgerError.value = false;
  try {
    const res: any = await listCreditLedger({
      bizType: ledgerBiz.value || undefined,
      beginTime: ledgerRange.value?.[0] || undefined,
      endTime: ledgerRange.value?.[1] || undefined,
      onlyMine: ledgerView.value === 'mine' || undefined,
      userId: ledgerView.value === 'tenant' ? ledgerUserId.value || undefined : undefined,
      pageNum: ledgerPage.pageNum,
      pageSize: ledgerPage.pageSize
    });
    ledgerRows.value = res.data?.rows || [];
    ledgerTotal.value = Number(res.data?.total || 0);
  } catch {
    ledgerError.value = true;
  } finally {
    ledgerLoading.value = false;
  }
};

const loadLedgerUsers = async () => {
  try {
    const res: any = await listLedgerUsers();
    ledgerUsers.value = res.data || [];
  } catch {
    ledgerUsers.value = [];
  }
};

const onSwitchView = () => {
  ledgerUserId.value = null;
  onSearch();
  void loadLedgerUsers();
};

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

const onSearch = () => {
  ledgerPage.pageNum = 1;
  void loadLedger();
};

const resetLedgerFilter = () => {
  ledgerBiz.value = '';
  ledgerRange.value = null;
  onSearch();
};

const subscribeAmountOf = (row: CreditLedgerVO): { perWeek: number; weeks: number } | null => {
  const m = (row.remark || '').match(/([\d,]+)\s*积分\/周\s*×\s*(\d+)\s*周/);
  if (!m) return null;
  return { perWeek: Number(m[1].replace(/,/g, '')), weeks: Number(m[2]) };
};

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
  void loadPlans();
  void loadLedger();
  void loadLedgerUsers();
  void loadPriceNote();
};

onMounted(() => {
  reloadAll();
});
</script>

<style scoped>
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.card-head > span:first-child {
  flex-shrink: 0;
  white-space: nowrap;
}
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
.load-error {
  margin-bottom: 12px;
}
.wallet-card :deep(.el-card__body) {
  padding: 12px 16px;
}
.wallet-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.wallet-bar__main {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
  min-width: 0;
}
.wallet-bar__label {
  color: var(--app-faint);
  font-size: var(--dcs-font-sm);
}
.wallet-bar__value {
  color: var(--app-text);
  font-size: var(--dcs-font-2xl);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.1;
}
.wallet-bar__hint {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
}
.wallet-bar__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.status-card :deep(.el-card__body) {
  padding-top: 12px;
}
.expired-alert {
  margin-bottom: 12px;
}
.sub-hero {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 1.55fr);
  align-items: stretch;
  margin-bottom: 12px;
  overflow: hidden;
  background: var(--app-surface);
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
}
.sub-hero__main {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  min-width: 0;
  padding: 16px 20px;
}
.sub-hero__title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.sub-hero__plan {
  color: var(--app-text);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
}
.sub-hero__due {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
}
.sub-hero__hint {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
}
.sub-hero__stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  min-width: 0;
}
.sub-stat {
  display: flex;
  flex-direction: column;
  gap: 3px;
  justify-content: center;
  min-width: 0;
  padding: 16px 14px;
  border-left: 1px solid var(--app-rule);
}
.sub-stat__label {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.3;
}
.sub-stat__value {
  color: var(--app-text);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}
.sub-stat__hint {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.3;
}
.sub-freeze-hint {
  padding: 8px 12px;
  margin-bottom: 10px;
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  background: var(--app-raised);
  border: 1px solid var(--app-rule);
  border-radius: var(--app-control-radius);
}
.sub-note-line {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
}
.sub-note-line b {
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 1100px) {
  .sub-hero {
    grid-template-columns: minmax(0, 1fr);
  }
  .sub-hero__stats {
    border-top: 1px solid var(--app-rule);
  }
}
@media (max-width: 640px) {
  .sub-hero__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .sub-stat {
    padding: 12px 14px;
    border-left: 0;
    border-bottom: 1px solid var(--app-rule);
  }
  .sub-stat:nth-child(odd) {
    border-right: 1px solid var(--app-rule);
  }
  .sub-stat:nth-last-child(-n + 2) {
    border-bottom: 0;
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
  height: calc(100% - 16px);
}
.plan-card.current {
  border-color: var(--app-control);
  background: var(--app-raised);
}
.plan-card.off {
  opacity: 0.62;
  filter: grayscale(0.5);
}
.plan-card.hot {
  border: 1px solid var(--app-primary);
  z-index: 2;
}
.plan-hot-badge {
  position: absolute;
  top: 8px;
  right: 12px;
  white-space: nowrap;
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
  color: var(--app-text);
}
.plan-price {
  font-size: var(--dcs-kpi-size);
  font-weight: 700;
  margin: 8px 0 10px;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.plan-per {
  font-size: 12px;
  color: var(--app-faint);
  font-weight: 400;
}
.plan-total {
  background: var(--app-raised);
  color: var(--app-muted);
  border-radius: var(--app-control-radius);
  padding: 4px 10px;
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 8px;
  align-self: flex-start;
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
.plan-tech {
  font-size: 11px;
  color: var(--app-faint);
  border-top: 1px solid var(--app-rule);
  padding-top: 6px;
  margin-bottom: 10px;
}
.rounds-basis {
  font-size: var(--dcs-font-xs);
  color: var(--app-faint);
}
.plan-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}
.plan-cur {
  position: absolute;
  top: 12px;
  right: 12px;
}
.plan-buy {
  align-self: flex-start;
  margin-left: 0 !important;
}
.boost-alert {
  margin-bottom: 12px;
}
.boost-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  padding: 14px 16px;
  margin-bottom: 16px;
  height: calc(100% - 16px);
  background: var(--app-surface);
}
.boost-card.off {
  opacity: 0.6;
  filter: grayscale(0.4);
}
.boost-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.boost-name {
  font-weight: 600;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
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
  line-height: 1.5;
}
.boost-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
  margin-top: 4px;
}
.ledger-filter {
  display: flex;
  flex-wrap: wrap;
  row-gap: 8px;
  gap: 8px;
  align-items: center;
}
.ledger-summary {
  margin: 12px 16px;
}
.ledger-summary-mine {
  margin: 12px 16px;
  font-size: 11px;
  color: var(--app-muted);
}
.ledger-table-wrap {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
}
.ledger-table-wrap :deep(.el-table) {
  min-width: 820px;
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: var(--app-surface);
  --el-table-row-hover-bg-color: var(--app-raised);
  --el-table-header-text-color: var(--app-faint);
  --el-table-text-color: var(--app-muted);
}
.ded-num {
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
.credit-src {
  font-size: 11px;
  color: var(--app-faint);
  font-weight: 400;
  line-height: 1.5;
}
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
.buy-dialog {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.buy-summary {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}
.buy-plan-name {
  color: var(--app-text);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
}
.buy-period {
  color: var(--app-faint);
  font-size: var(--dcs-font-sm);
}
.buy-rows {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  overflow: hidden;
}
.buy-row {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 12px;
  border-bottom: 1px solid var(--app-rule);
  font-size: var(--dcs-font-base);
  color: var(--app-muted);
}
.buy-row:last-child {
  border-bottom: 0;
}
.buy-row > span:first-child {
  color: var(--app-faint);
  flex-shrink: 0;
}
.buy-row > span:last-child {
  color: var(--app-text);
  text-align: right;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.buy-row--strong > span:last-child {
  font-weight: 600;
}
.buy-short {
  color: var(--dcs-color-danger) !important;
}
.buy-warn {
  padding: 8px 12px;
  border-radius: var(--app-control-radius);
  background: var(--dcs-color-warning-light-9);
  color: var(--dcs-color-warning);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
}
.buy-rules {
  padding: 8px 12px;
  border-radius: var(--app-control-radius);
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 11px;
  line-height: 1.6;
}
.price-note {
  min-height: 180px;
}
.pn-sub {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  margin-bottom: 10px;
}
.pn-stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 12px;
}
.pn-stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
  min-width: 0;
}
.pn-stat--wide {
  grid-column: 1 / -1;
}
.pn-stat__label {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}
.pn-stat__value {
  color: var(--app-text);
  font-size: var(--dcs-font-2xl);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
  overflow-wrap: anywhere;
}
.pn-stat__hint {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  overflow-wrap: anywhere;
}
.pn-notice {
  padding: 9px 12px;
  margin-bottom: 12px;
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: var(--app-control-radius);
  background: var(--dcs-color-warning-light-9);
  color: var(--dcs-color-warning);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.pn-table {
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  overflow: hidden;
  margin-bottom: 12px;
}
.pn-row {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) 88px minmax(0, 0.9fr);
  gap: 10px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--app-rule);
  font-size: var(--dcs-font-base);
  color: var(--app-text);
}
.pn-row:last-child {
  border-bottom: 0;
}
.pn-row--head {
  background: var(--app-raised);
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}
.pn-scope {
  min-width: 0;
  overflow-wrap: anywhere;
}
.pn-value {
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}
.pn-desc {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
}
.pn-rules {
  margin: 0;
  padding: 10px 12px;
  list-style: none;
  border-top: 1px solid var(--app-rule);
  color: var(--app-muted);
  font-size: 11px;
  line-height: 1.7;
}
.pn-rules li::before {
  content: '·';
  margin-right: 6px;
  color: var(--app-faint);
  font-weight: 700;
}
@media (max-width: 640px) {
  .pn-stats {
    grid-template-columns: minmax(0, 1fr);
  }
  .pn-row {
    grid-template-columns: minmax(0, 1fr) auto;
    row-gap: 4px;
  }
  .pn-row--head {
    display: none;
  }
  .pn-scope {
    grid-column: 1 / -1;
  }
  .pn-desc {
    text-align: right;
  }
}
@media (max-width: 760px) {
  .ledger-pager {
    overflow-x: auto;
    justify-content: flex-start;
    padding: 0 12px 12px;
  }
}
</style>
