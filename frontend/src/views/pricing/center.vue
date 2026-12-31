<template>
  <div class="dcs-ops-page pricing-page">
    <OperationsPageHeader
      title="定价中心"
      subtitle="生效倍率 = 模型（有值）> 厂商（有值）> 默认 K，只取一层不相乘；留空继承、清空恢复继承"
    >
      <template #actions>
        <el-button
          v-hasPermi="['smartdock:pricing:manage']"
          type="primary"
          :loading="previewLoading"
          :disabled="!canManage || !hasDirtyEdits || loading || previewLoading"
          @click="openMultiplierPreview"
        >
          保存并发布
        </el-button>
      </template>
    </OperationsPageHeader>

    <!-- 无权限态（后端 403 或平台管理员标记为 false）：说明页，不弹原始错误 toast -->
    <el-card v-if="forbidden" shadow="never" class="pricing-card">
      <div class="ui-empty">
        <p class="ui-empty__title">仅平台管理员可使用定价中心</p>
        <p class="ui-empty__hint">当前账号没有平台管理员权限，无法查看与调整倍率、成本价与套餐</p>
      </div>
    </el-card>

    <!-- 失败态：请求层已提示，页面给重试入口 -->
    <div v-else-if="loadError" class="pricing-state">
      <el-alert type="error" :closable="false" show-icon :title="loadErrorTitle" />
      <el-button class="pricing-state__btn" @click="reloadAll">重试</el-button>
    </div>

    <!-- 初始加载态 -->
    <el-card v-else-if="!overview" v-loading="loading" shadow="never" class="pricing-card pricing-state-card">
      <div v-if="!loading" class="ui-empty">
        <p class="ui-empty__title">暂无定价数据</p>
        <p class="ui-empty__hint">点击重试重新加载</p>
        <el-button size="small" @click="reloadAll">重试</el-button>
      </div>
    </el-card>

    <div v-else v-loading="loading" class="pricing-body">
      <!-- D18：顶部可操作体检条（无问题不渲染） -->
      <div v-if="healthIssues.length" class="health-bar">
        <div v-for="issue in healthIssues" :key="issue.key" class="health-row">
          <span class="ui-pill" :class="issue.badgeClass">{{ issue.badge }}</span>
          <span class="health-text">{{ issue.text }}</span>
          <el-button size="small" plain @click="onHealthAction(issue.key)">{{ issue.actionLabel }}</el-button>
        </div>
      </div>

      <!-- D01：保存结果常驻可关警告条（0 生效 / 失败 / 有跳过项） -->
      <div v-if="saveBanner" class="bar save-banner" :class="saveBanner.tone === 'danger' ? 'bar--danger' : 'bar--warn'">
        <div class="save-banner-head">
          <span class="bar-title">{{ saveBanner.title }}</span>
          <el-button link size="small" @click="saveBanner = null">关闭</el-button>
        </div>
        <ul v-if="saveBanner.items.length" class="bar-list">
          <li v-for="(line, idx) in saveBanner.items" :key="idx">{{ line }}</li>
        </ul>
      </div>

      <!-- Q3：publish 被拦截时的缺失清单 + 去补成本 -->
      <div v-if="publishBlocked" class="bar bar--danger save-banner">
        <div class="save-banner-head">
          <span class="bar-title">{{ publishBlockedTitle }}</span>
          <el-button link size="small" @click="publishBlocked = null">关闭</el-button>
        </div>
        <ul v-if="publishBlocked.missingCosts.length" class="bar-list">
          <li v-for="m in publishBlocked.missingCosts" :key="`${m.provider}/${m.modelName}`">{{ m.provider }} / {{ m.modelName }}</li>
        </ul>
        <ul v-if="publishBlocked.reasons.length" class="bar-list">
          <li v-for="(item, idx) in publishBlocked.reasons" :key="`reason-${idx}`">{{ item }}</li>
        </ul>
        <div class="publish-blocked-actions">
          <el-button v-hasPermi="['smartdock:pricing:manage']" type="primary" size="small" @click="goFixCosts">去补成本</el-button>
        </div>
      </div>

      <!-- 顶部设置条 -->
      <el-card shadow="never" class="pricing-card">
        <div class="settings-bar">
          <div class="settings-item">
            <label class="settings-label" for="pricing-default-k">默认倍率 K</label>
            <el-input
              id="pricing-default-k"
              v-model="defaultDisplay"
              class="settings-k-input"
              placeholder="1.67"
              :disabled="!canManage"
              aria-label="默认倍率 K"
            />
            <span class="ui-pill ui-pill--muted">用满毛利 {{ marginHintPct }}%</span>
          </div>
          <div class="settings-item">
            <span class="settings-label">当前最低生效倍率</span>
            <strong class="settings-value">{{ formatMultiplier(minEffectiveInfo.value) }}</strong>
            <span class="settings-sub">{{ minEffectiveInfo.text }}</span>
          </div>
          <div class="settings-item">
            <span class="settings-label">随包参考价</span>
            <span class="settings-value settings-value--text">{{ overview.snapshotDate }} · {{ overview.referenceModelCount }} 个模型</span>
          </div>
        </div>
        <p class="settings-tip">
          生效倍率 = 模型（有值）&gt; 厂商（有值）&gt; 默认 K，只取一层不相乘；留空继承、清空恢复继承；积分价 = ROUND_HALF_UP(未取整成本 × 生效倍率 × 100)。
        </p>

        <!-- 待生效预约列表 -->
        <div v-if="overview.pendingChanges && overview.pendingChanges.length" id="pricing-pending-block" class="pending-block">
          <div class="pending-title">待生效预约（{{ overview.pendingChanges.length }}）</div>
          <div class="pending-list">
            <div
              v-for="(p, idx) in overview.pendingChanges"
              :key="`${pendingKey(p)}-${idx}`"
              class="pending-row"
            >
              <span class="pending-scope" :title="scopeTargetText(p)">{{ scopeTargetText(p) }}</span>
              <span class="pending-val">新值 {{ formatChangeValue(p.newValue) }}</span>
              <span class="pending-time">生效 {{ formatDateTime(p.effectiveAt) }}</span>
              <span class="pending-reason" :title="p.reason || ''">{{ p.reason || '—' }}</span>
              <el-button
                v-hasPermi="['smartdock:pricing:manage']"
                link
                type="primary"
                size="small"
                :loading="cancellingKey === pendingKey(p)"
                @click="onCancelPending(p)"
              >
                取消
              </el-button>
            </div>
          </div>
        </div>
      </el-card>

      <!-- 模型价格：按厂商分组 -->
      <el-card id="pricing-models-card" shadow="never" class="pricing-card">
        <template #header>
          <div class="card-head">
            <div class="card-head__text">
              <span class="card-title">模型价格</span>
              <span class="card-sub">按厂商分组 · 模型倍率留空 = 继承上一层 · 改成本价立即参与积分价计算</span>
            </div>
            <el-input
              v-model="searchKeyword"
              class="search-input"
              clearable
              placeholder="搜索模型名…"
              :prefix-icon="Search"
              aria-label="搜索模型名"
            />
          </div>
        </template>

        <p class="mobile-scroll-hint">← 左右滑动查看全部列 →</p>
        <div v-if="!filteredProviders.length" class="ui-empty">
          <p class="ui-empty__title">{{ searchKeyword.trim() ? '没有匹配的模型' : '暂无模型参考价' }}</p>
          <p class="ui-empty__hint">{{ searchKeyword.trim() ? '换个关键词试试' : '随包参考价清单为空' }}</p>
        </div>
        <div v-else class="provider-list">
          <div v-for="g in filteredProviders" :key="g.provider" class="provider-group">
            <!-- 厂商行 -->
            <div class="provider-head">
              <button type="button" class="provider-toggle" :aria-expanded="isGroupOpen(g.provider)" @click="toggleGroup(g.provider)">
                <span class="provider-arrow" :class="{ open: isGroupOpen(g.provider) }">▸</span>
                <b class="provider-name">{{ g.label || g.provider }}</b>
                <span class="provider-code">{{ g.provider }}</span>
                <span class="provider-count">{{ g.models.length }} 个模型</span>
              </button>
              <div class="provider-controls">
                <span class="provider-label">厂商倍率</span>
                <el-input
                  v-model="providerDrafts[g.provider]"
                  class="mult-input"
                  :placeholder="`留空继承默认 ${formatMultiplier(localDefaultK)}`"
                  :disabled="!canManage"
                  :aria-label="`${g.label || g.provider} 厂商倍率`"
                />
                <el-button
                  v-if="canManage && (trimText(providerDrafts[g.provider]) !== '' || g.providerMultiplier != null)"
                  link
                  type="primary"
                  size="small"
                  @click="clearProviderDraft(g.provider)"
                >
                  恢复继承
                </el-button>
                <span class="provider-eff">
                  生效 <b>{{ formatMultiplier(providerEffective(g).value) }}</b>
                  <span class="ui-pill" :class="sourcePillClass(providerEffective(g).source)">{{ sourceLabel(providerEffective(g).source) }}</span>
                </span>
              </div>
            </div>

            <!-- 模型表 -->
            <div v-if="isGroupOpen(g.provider)" class="provider-body">
              <div class="model-scroll">
                <div class="model-cols">
                  <span>模型</span>
                  <span>参考价（入 / 缓存 / 出）</span>
                  <span>成本价（元，可改）</span>
                  <span>模型倍率</span>
                  <span>生效倍率</span>
                  <span>积分价（入 / 缓存 / 出）</span>
                </div>
                <div v-for="m in g.models" :key="modelKey(g.provider, m.modelName)" class="model-row">
                  <div class="model-name">
                    <span class="model-title">{{ m.displayName || m.modelName }}</span>
                    <span class="model-id">{{ m.modelName }}</span>
                    <span v-if="m.configured" class="ui-pill ui-pill--pos model-flag">已配置</span>
                    <span v-if="!m.cost" class="ui-pill ui-pill--warn model-flag">缺成本</span>
                  </div>
                  <div class="model-cell model-ref">{{ formatCostTriple(m.referenceCost) }}</div>
                  <div class="model-cell">
                    <div class="model-cost-line">
                      <span class="model-cost">{{ formatCostTriple(m.cost) }}</span>
                      <el-button
                        v-hasPermi="['smartdock:pricing:manage']"
                        link
                        type="primary"
                        size="small"
                        @click="openCostDialog(g, m)"
                      >
                        改成本价
                      </el-button>
                      <el-button
                        v-if="!isFreeCost(m.cost)"
                        v-hasPermi="['smartdock:pricing:manage']"
                        link
                        type="primary"
                        size="small"
                        :loading="markFreeKey === modelKey(g.provider, m.modelName)"
                        @click="onMarkFree(g, m)"
                      >
                        标记免费（成本 0）
                      </el-button>
                    </div>
                  </div>
                  <div class="model-cell model-mult">
                    <el-input
                      v-model="modelDrafts[modelKey(g.provider, m.modelName)]"
                      class="mult-input"
                      :placeholder="modelInheritPlaceholder(g)"
                      :disabled="!canManage"
                      :aria-label="`${m.modelName} 模型倍率`"
                    />
                    <el-button
                      v-if="canManage && (trimText(modelDrafts[modelKey(g.provider, m.modelName)]) !== '' || m.modelMultiplier != null)"
                      link
                      type="primary"
                      size="small"
                      @click="clearModelDraft(g.provider, m.modelName)"
                    >
                      恢复继承
                    </el-button>
                  </div>
                  <div class="model-cell model-eff">
                    <b>{{ formatMultiplier(effectiveOf(g, m).value) }}</b>
                    <span class="ui-pill" :class="sourcePillClass(effectiveOf(g, m).source)">{{ sourceLabel(effectiveOf(g, m).source) }}</span>
                  </div>
                  <div class="model-cell model-credit">
                    <span v-if="!m.cost" class="model-dash">—</span>
                    <span v-else-if="isFreeCost(m.cost)" class="ui-pill ui-pill--pos">免费</span>
                    <template v-else>
                      <span class="credit-nums">{{ formatCreditValue(localCreditPrice(g, m)) }}</span>
                      <span v-if="localCreditPrice(g, m)" class="model-meta">
                        约 {{ formatThousands(localCreditPrice(g, m)!.roundCredits) }} 积分/轮
                      </span>
                    </template>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </el-card>

      <!-- 套餐区 -->
      <el-card id="pricing-plans-card" shadow="never" class="pricing-card">
        <template #header>
          <div class="card-head">
            <div class="card-head__text">
              <span class="card-title">套餐</span>
              <span class="card-sub">只填整期价 + 一期积分：自动算按量折扣 / 参考利润 / 保底利润；三档模板只预填编辑弹窗</span>
            </div>
          </div>
        </template>

        <div class="template-grid">
          <div v-for="tpl in PLAN_TEMPLATES" :key="tpl.planCode" class="template-card">
            <div class="template-head">
              <b>{{ tpl.label }}</b>
              <span class="template-code">{{ tpl.planCode }}</span>
            </div>
            <div class="template-price">¥{{ tpl.priceYuan }} <span>/ {{ tpl.durationWeeks }} 周</span></div>
            <div class="template-credits">一期 {{ formatThousands(tpl.totalCredits) }} 积分</div>
            <el-button v-hasPermi="['smartdock:pricing:manage']" size="small" plain @click="applyTemplate(tpl)">应用模板</el-button>
          </div>
        </div>

        <div v-if="!subscribePlans.length" class="ui-empty">
          <p class="ui-empty__title">还没有订阅套餐</p>
          <p class="ui-empty__hint">点上方模板卡「应用模板」预填并保存一条订阅套餐</p>
        </div>
        <div v-else class="plan-grid">
          <div
            v-for="p in subscribePlans"
            :key="p.id"
            class="plan-card"
            :class="{ 'plan-card--off': !isPlanEnabled(p.enabled) }"
          >
            <div class="plan-card-head">
              <div>
                <b class="plan-name">{{ p.planName }}</b>
                <span class="plan-code">{{ p.planCode }}</span>
              </div>
              <span class="ui-pill" :class="isPlanEnabled(p.enabled) ? 'ui-pill--pos' : 'ui-pill--muted'">
                {{ isPlanEnabled(p.enabled) ? '在售' : '已停售' }}
              </span>
            </div>
            <div class="plan-price-row">¥{{ formatPlanPrice(p.priceYuan) }} <span>/ {{ p.durationWeeks }} 周</span></div>
            <ul class="plan-facts">
              <li>一期 {{ formatThousands(p.totalCredits) }} 积分 · 每周 {{ formatThousands(p.weeklyCredits) }}</li>
              <li>{{ p.windowHours }}h 窗口 {{ formatThousands(p.windowCredits) }} 积分</li>
              <li>按量折扣 <b>{{ formatDiscountRatio(p.discount) }}</b></li>
            </ul>
            <div class="plan-profit">
              <div class="profit-row">
                <span>参考利润</span>
                <b>{{ formatProfitPct(p.referenceProfit) }}</b>
              </div>
              <div class="profit-row">
                <span>保底利润</span>
                <span class="profit-right">
                  <b>{{ formatProfitPct(p.floorProfit) }}</b>
                  <span class="ui-pill" :class="profitPillClass(p.profitLevel)">{{ profitLevelLabel(p.profitLevel, p.blocking) }}</span>
                </span>
              </div>
            </div>
            <div class="plan-actions">
              <el-button v-hasPermi="['smartdock:pricing:manage']" size="small" @click="openPlanEdit(p)">编辑</el-button>
              <el-button
                v-hasPermi="['smartdock:pricing:manage']"
                size="small"
                :loading="statusBusyId === p.id"
                @click="onTogglePlan(p)"
              >
                {{ isPlanEnabled(p.enabled) ? '下架' : '上架' }}
              </el-button>
            </div>
          </div>
        </div>
      </el-card>

      <!-- 变更记录 -->
      <el-card shadow="never" class="pricing-card">
        <template #header>
          <div class="card-head">
            <div class="card-head__text">
              <span class="card-title">变更记录</span>
              <span class="card-sub">最近 20 条 · 谁 / 何时 / 范围 / 旧 → 新 / 原因 / 生效时间 / 状态</span>
            </div>
          </div>
        </template>

        <el-alert v-if="logsError" type="error" :closable="false" show-icon :title="`变更记录加载失败：${logsError}`" class="pricing-alert" />
        <div v-else-if="!logsLoading && !logs.length" class="ui-empty">
          <p class="ui-empty__title">暂无变更记录</p>
          <p class="ui-empty__hint">保存倍率、成本价或套餐后，变更会记录在这里</p>
        </div>
        <div v-else class="log-scroll" v-loading="logsLoading">
          <div class="log-cols">
            <span>谁</span>
            <span>何时</span>
            <span>范围</span>
            <span>旧 → 新</span>
            <span>原因</span>
            <span>生效时间</span>
            <span>状态</span>
          </div>
          <div v-for="(log, idx) in logs" :key="log.operId ?? idx" class="log-row">
            <span class="log-who">{{ log.operName || '—' }}</span>
            <span>{{ formatDateTime(log.operTime) }}</span>
            <span class="log-scope" :title="scopeTargetText(log)">{{ scopeTargetText(log) }}</span>
            <span class="log-change">{{ formatChangeValue(log.oldValue) }} → {{ formatChangeValue(log.newValue) }}</span>
            <span class="log-reason" :title="log.reason || ''">{{ log.reason || '—' }}</span>
            <span>{{ log.effectiveAt ? formatDateTime(log.effectiveAt) : '立即生效' }}</span>
            <span class="log-status">{{ log.status || '—' }}</span>
          </div>
        </div>
      </el-card>
    </div>

    <!-- 改成本价弹窗 -->
    <el-dialog
      v-model="costDialog.visible"
      :title="`改成本价 · ${costDialog.provider} / ${costDialog.modelName}`"
      width="min(740px, 94vw)"
      append-to-body
    >
      <div class="cost-ref">
        <span class="preview-label">参考价（CNY / 百万 token）</span>
        <span class="cost-ref-val">{{ costDialog.referenceCost ? formatCostTriple(costDialog.referenceCost) : '无参考价' }}</span>
        <el-button v-if="costDialog.referenceCost" size="small" plain @click="adoptReferenceCost">采用参考价</el-button>
      </div>

      <!-- D02：批量粘贴成本入口 -->
      <div class="batch-block">
        <div class="batch-head">
          <span class="preview-label">批量粘贴</span>
          <span class="batch-hint">每行一个：provider/model=输入,缓存读,输出 或 provider/model=free</span>
          <el-button size="small" plain @click="toggleBatchPaste">{{ costDialog.batchOpen ? '收起批量粘贴' : '批量粘贴' }}</el-button>
        </div>
        <div v-if="costDialog.batchOpen" class="batch-body">
          <el-input
            v-model="costDialog.batchText"
            type="textarea"
            :rows="5"
            class="batch-textarea"
            aria-label="批量粘贴成本"
            placeholder="MAGPIE/auto/deepseek-v4.1-flash=3,0.3,12&#10;OPENROUTER/openrouter/free=free&#10;空行与 # 开头行忽略"
          />
          <div v-if="batchRows.length" class="batch-scroll">
            <div class="batch-cols">
              <span>行号</span>
              <span>厂商</span>
              <span>模型</span>
              <span>输入</span>
              <span>缓存读</span>
              <span>输出</span>
              <span>是否免费</span>
            </div>
            <div
              v-for="row in batchRows"
              :key="row.line"
              class="batch-row"
              :class="{ 'batch-row--error': !!row.error }"
            >
              <template v-if="!row.error">
                <span>{{ row.line }}</span>
                <span>{{ row.provider }}</span>
                <span class="batch-model" :title="row.modelName">{{ row.modelName }}</span>
                <span>{{ formatCostSmart(row.input) }}</span>
                <span>{{ formatCostSmart(row.cachedInput) }}</span>
                <span>{{ formatCostSmart(row.output) }}</span>
                <span>{{ row.free ? '免费' : '否' }}</span>
              </template>
              <template v-else>
                <span>{{ row.line }}</span>
                <span class="batch-error">第 {{ row.line }} 行：{{ row.error }}</span>
              </template>
            </div>
          </div>
          <p v-else class="batch-note">粘贴后在此预览解析结果（行号 / 厂商 / 模型 / 输入·缓存读·输出 / 是否免费），错行标红指到行号。</p>
          <div v-if="costDialog.batchError" class="bar bar--danger">{{ costDialog.batchError }}</div>
          <div class="batch-actions">
            <span class="batch-stats">
              有效 {{ batchValidCount }} 项{{ batchErrorCount ? `，错误 ${batchErrorCount} 行` : '' }}
            </span>
            <el-button
              type="primary"
              size="small"
              :loading="costDialog.batchImporting"
              :disabled="!batchCanImport"
              @click="onBatchImport"
            >
              确认导入（{{ batchValidCount }} 项）
            </el-button>
          </div>
        </div>
      </div>

      <div class="cost-grid">
        <label class="cost-field">
          <span class="preview-label">输入成本</span>
          <el-input-number v-model="costDialog.cost.input" :min="0" :precision="6" :step="0.01" controls-position="right" />
        </label>
        <label class="cost-field">
          <span class="preview-label">缓存输入成本</span>
          <el-input-number v-model="costDialog.cost.cachedInput" :min="0" :precision="6" :step="0.01" controls-position="right" />
        </label>
        <label class="cost-field">
          <span class="preview-label">输出成本</span>
          <el-input-number v-model="costDialog.cost.output" :min="0" :precision="6" :step="0.01" controls-position="right" />
        </label>
      </div>

      <!-- 纯前端「订阅等效成本」小计算器：只换算展示，不写库 -->
      <div class="calc-block">
        <div class="calc-title">订阅等效成本（纯前端换算，不写库）</div>
        <div class="calc-grid">
          <label class="cost-field">
            <span class="preview-label">月费</span>
            <el-input-number
              v-model="costDialog.calc.fee"
              :min="0"
              :precision="4"
              :controls="false"
              placeholder="如 10"
              aria-label="月费"
            />
          </label>
          <label class="cost-field">
            <span class="preview-label">月额度</span>
            <el-input-number
              v-model="costDialog.calc.quota"
              :min="0"
              :precision="4"
              :controls="false"
              placeholder="如 200"
              aria-label="月额度"
            />
          </label>
          <div class="cost-field">
            <span class="preview-label">模型牌价（输入 / 缓存输入 / 输出）</span>
            <div class="calc-list-inputs">
              <el-input-number v-model="costDialog.calc.listInput" :min="0" :precision="4" :controls="false" placeholder="输入" aria-label="模型牌价输入" />
              <el-input-number
                v-model="costDialog.calc.listCached"
                :min="0"
                :precision="4"
                :controls="false"
                placeholder="缓存"
                aria-label="模型牌价缓存输入"
              />
              <el-input-number
                v-model="costDialog.calc.listOutput"
                :min="0"
                :precision="4"
                :controls="false"
                placeholder="输出"
                aria-label="模型牌价输出"
              />
            </div>
          </div>
        </div>
        <div class="calc-result">
          <template v-if="calcResult">
            <span>等效折扣 {{ formatPercentSmart(calcResult.ratio) }}</span>
            <span>等效成本价 {{ formatCostSmart(calcResult.input) }} / {{ formatCostSmart(calcResult.cachedInput) }} / {{ formatCostSmart(calcResult.output) }}</span>
            <span class="calc-note">等效成本价 = 牌价 ×（月费 ÷ 月额度）</span>
          </template>
          <span v-else class="calc-note">填写月费、月额度与模型牌价后自动换算（不写库，不改变上方成本输入）</span>
        </div>
      </div>

      <div class="preview-form">
        <div class="preview-field">
          <span class="preview-label">生效时间</span>
          <el-radio-group v-model="costDialog.effectiveMode">
            <el-radio value="now">立即生效</el-radio>
            <el-radio value="schedule">预约生效</el-radio>
          </el-radio-group>
          <el-date-picker
            v-if="costDialog.effectiveMode === 'schedule'"
            v-model="costDialog.effectiveAt"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss+08:00"
            placeholder="选择生效时间"
            class="preview-date"
          />
        </div>
        <div class="preview-field preview-field--reason">
          <span class="preview-label">调整原因（写入变更记录）</span>
          <el-input
            v-model="costDialog.reason"
            class="reason-input"
            maxlength="200"
            show-word-limit
            placeholder="例如：采用实际进价 / 订阅等效成本"
          />
        </div>
      </div>

      <template #footer>
        <el-button :disabled="costDialog.previewing" @click="costDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="costDialog.previewing" @click="onCostPreview">预览</el-button>
      </template>
    </el-dialog>

    <!-- 改价影响预览弹窗（倍率 / 成本共用） -->
    <el-dialog v-model="previewDialog.visible" title="改价影响预览" width="min(860px, 94vw)" append-to-body>
      <div class="preview-body">
        <div v-for="(item, idx) in previewDialog.items" :key="idx" class="preview-item">
          <div class="preview-change-head">
            <b>{{ item.label }}</b>
            <span class="preview-change-val">{{ item.oldText }} → {{ item.newText }}</span>
          </div>

          <div v-if="pendingConflictText(item.preview.pendingConflict)" class="bar bar--warn">{{ pendingConflictText(item.preview.pendingConflict) }}</div>
          <div v-if="item.preview.blocked" class="bar bar--danger">
            <div class="bar-title">不能保存：存在阻止项</div>
            <ul class="bar-list">
              <li v-for="(reason, ri) in blockedReasonList(item.preview)" :key="ri">{{ reason }}</li>
            </ul>
          </div>
          <div v-else-if="item.preview.requiresLowMarginConfirm" class="bar bar--warn">
            部分在售套餐保底利润进入 0–20% 区间（需确认后保存）
          </div>

          <div class="preview-section">
            <div class="preview-section-title">受影响模型（{{ item.preview.affectedModels.length }}）</div>
            <div v-if="!item.preview.affectedModels.length" class="preview-empty">没有受影响的已配置模型</div>
            <div v-else class="preview-scroll">
              <div class="pv-cols pv-cols-model">
                <span>模型</span>
                <span>生效倍率 旧 → 新</span>
                <span>积分价 旧 → 新（入 / 缓存 / 出）</span>
              </div>
              <div
                v-for="am in item.preview.affectedModels"
                :key="`${am.provider || ''}-${am.modelName}`"
                class="pv-row pv-cols-model"
              >
                <span class="pv-model" :title="am.modelName">{{ am.provider ? `${am.provider} / ` : '' }}{{ am.displayName || am.modelName }}</span>
                <span>{{ formatMultiplier(am.oldEffectiveMultiplier) }} → {{ formatMultiplier(am.newEffectiveMultiplier) }}</span>
                <span class="pv-nums">{{ formatCreditValue(am.oldCreditPrice) }} → {{ formatCreditValue(am.newCreditPrice) }}</span>
              </div>
            </div>
          </div>

          <div class="preview-section">
            <div class="preview-section-title">在售套餐影响（{{ item.preview.planImpacts.length }}）</div>
            <div v-if="!item.preview.planImpacts.length" class="preview-empty">没有受影响的在售套餐</div>
            <div v-else class="preview-scroll">
              <div class="pv-cols pv-cols-plan">
                <span>套餐</span>
                <span>参考利润 旧 → 新</span>
                <span>保底利润 旧 → 新</span>
                <span>状态</span>
              </div>
              <div
                v-for="pi in item.preview.planImpacts"
                :key="pi.planCode"
                class="pv-row pv-cols-plan"
              >
                <span class="pv-model">{{ pi.planName }}</span>
                <span>{{ formatProfitPct(pi.oldReferenceProfit) }} → {{ formatProfitPct(pi.newReferenceProfit) }}</span>
                <span>{{ formatProfitPct(pi.oldFloorProfit) }} → {{ formatProfitPct(pi.newFloorProfit) }}</span>
                <span class="ui-pill" :class="profitPillClass(profitLevelOf(pi.newFloorProfit))">
                  {{ profitLevelLabel(profitLevelOf(pi.newFloorProfit), pi.newBlocking) }}
                </span>
              </div>
            </div>
          </div>

          <div class="preview-section">
            <div class="preview-section-title">当前租户价差（{{ item.preview.currentTenantPriceDiff.length }}）</div>
            <div v-if="!item.preview.currentTenantPriceDiff.length" class="preview-empty">当前租户没有已配置模型价差</div>
            <div v-else class="preview-scroll">
              <div class="pv-cols pv-cols-diff">
                <span>模型</span>
                <span>模式</span>
                <span>旧显式积分价（入 / 缓存 / 出）</span>
                <span>新显式积分价（入 / 缓存 / 出）</span>
              </div>
              <div
                v-for="d in item.preview.currentTenantPriceDiff"
                :key="`${d.provider || ''}-${d.modelName}`"
                class="pv-row pv-cols-diff"
              >
                <span class="pv-model" :title="d.modelName">{{ d.provider ? `${d.provider} / ` : '' }}{{ d.modelName }}</span>
                <span>{{ modeText(d.oldMode) }} → {{ modeText(d.newMode) }}</span>
                <span class="pv-nums">{{ formatDiffPrice(d.oldMode, d.oldInput, d.oldCachedInput, d.oldOutput) }}</span>
                <span class="pv-nums">{{ formatDiffPrice(d.newMode, d.newInput, d.newCachedInput, d.newOutput) }}</span>
              </div>
            </div>
          </div>
        </div>

        <div class="preview-form">
          <div class="preview-field">
            <span class="preview-label">生效时间</span>
            <el-radio-group v-model="previewDialog.effectiveMode" :disabled="previewDialog.saving">
              <el-radio value="now">立即生效</el-radio>
              <el-radio value="schedule">预约生效</el-radio>
            </el-radio-group>
            <el-date-picker
              v-if="previewDialog.effectiveMode === 'schedule'"
              v-model="previewDialog.effectiveAt"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm:ss+08:00"
              placeholder="选择生效时间"
              class="preview-date"
              :disabled="previewDialog.saving"
            />
          </div>
          <div class="preview-field preview-field--reason">
            <span class="preview-label">调整原因（写入变更记录）</span>
            <el-input
              v-model="previewDialog.reason"
              class="reason-input"
              maxlength="200"
              show-word-limit
              placeholder="例如：开源版限时促销"
              :disabled="previewDialog.saving"
            />
          </div>
          <div v-if="previewNeedsConfirm && !previewBlocked" class="bar bar--warn preview-confirm">
            <el-checkbox v-model="previewDialog.confirmLowMargin" :disabled="previewDialog.saving">
              我已知晓：部分在售套餐保底利润处于 0–20%，确认继续保存
            </el-checkbox>
          </div>
          <div v-if="previewDialog.effectiveMode === 'schedule' && previewDialog.effectiveAt && !previewScheduleState.valid" class="preview-error">
            预约生效时间必须晚于当前时间
          </div>
          <div v-if="previewDialog.error" class="bar bar--danger">{{ previewDialog.error }}</div>
        </div>
      </div>

      <template #footer>
        <el-button :disabled="previewDialog.saving" @click="previewDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="previewDialog.saving" :disabled="!previewCanConfirm" @click="confirmPreviewSave">
          {{ previewDialog.effectiveMode === 'schedule' ? '确认预约' : '确认保存' }}
        </el-button>
      </template>
    </el-dialog>

    <!-- 套餐编辑弹窗（模板预填 / 编辑已有套餐共用） -->
    <el-dialog
      v-model="planDialog.visible"
      :title="planDialog.isNew ? `应用模板 · ${planDialog.form.planName}` : `编辑套餐 · ${planDialog.form.planName}`"
      width="min(580px, 94vw)"
      append-to-body
    >
      <div v-if="planActiveSubscribers > 0" class="plan-warn-red">
        当前有 {{ planActiveSubscribers }} 家租户在订此档，修改条款将立即影响它们（已扣费用不退）。
      </div>

      <div class="plan-form-grid">
        <label class="cost-field">
          <span class="preview-label">整期价（元）</span>
          <el-input-number v-model="planDialog.form.priceYuan" :min="0" :precision="2" :step="10" controls-position="right" />
        </label>
        <label class="cost-field">
          <span class="preview-label">周期（周）</span>
          <el-input-number v-model="planDialog.form.durationWeeks" :min="1" :max="52" :precision="0" controls-position="right" />
        </label>
        <label class="cost-field">
          <span class="preview-label">一期积分</span>
          <el-input-number v-model="planDialog.form.totalCredits" :min="0" :step="1000" :precision="0" controls-position="right" />
        </label>
      </div>

      <div class="plan-derived">
        <div class="derived-item">
          <span>按量折扣</span><b>{{ planMetrics.discountLabel }}</b>
        </div>
        <div class="derived-item">
          <span>每周上限</span><b>{{ formatThousands(planMetrics.weeklyCredits) }}</b>
        </div>
        <div class="derived-item">
          <span>{{ planMetrics.windowHours }}h 窗口</span><b>{{ formatThousands(planMetrics.windowCredits) }}</b>
        </div>
        <div class="derived-item">
          <span>参考利润</span><b>{{ formatProfitPct(planMetrics.referenceProfit) }}</b>
        </div>
        <div class="derived-item">
          <span>保底利润</span><b>{{ formatProfitPct(planMetrics.floorProfit) }}</b>
          <span class="ui-pill" :class="profitPillClass(planMetrics.profitLevel)">{{ profitLevelLabel(planMetrics.profitLevel) }}</span>
        </div>
      </div>
      <p class="plan-formula">
        按量折扣 = 整期价 × 100 ÷ 一期积分；参考利润按默认倍率 {{ formatMultiplier(planDefaultK) }}，保底利润按当前最低生效倍率
        {{ formatMultiplier(planMinK) }}；免费模型（成本价 0）不参与保底。
      </p>

      <div v-if="planBlocked" class="bar bar--danger">保底利润 &lt; 0，不能保存：请提高整期价或减少一期积分。</div>
      <div v-else-if="planNeedsLowMargin" class="bar bar--warn">
        <el-checkbox v-model="planDialog.confirmLowMargin">保底利润处于 0–20%，我确认继续保存</el-checkbox>
      </div>
      <div v-if="planActiveSubscribers > 0 && planTermsChanged" class="bar bar--warn">
        <el-checkbox v-model="planDialog.confirmExisting">
          我已知晓：条款变更将立即影响 {{ planActiveSubscribers }} 家在订租户
        </el-checkbox>
      </div>
      <div v-if="planDialog.error" class="bar bar--danger">{{ planDialog.error }}</div>

      <template #footer>
        <el-button :disabled="planDialog.saving" @click="planDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="planDialog.saving" :disabled="!planCanSave" @click="onSavePlan">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script lang="ts">
/**
 * 定价中心纯函数（计划 §4.2 / §4.3 / §5.1）：
 * 三层倍率只取一层、积分价 ROUND_HALF_UP、套餐折扣与双利润、金额/时间格式化、草稿校验、订阅等效成本。
 * 放在普通 <script> 块导出，供 vitest 直接单测；页面交互在下方 <script setup>。
 */
import type {
  EffectiveFrom,
  PricingCenterOverviewVo as PricingOverviewData,
  PricingCostVo,
  PricingCreditPriceVo,
  PricingProviderVo,
  ProfitLevel
} from '@/api/pricing/center';

export interface PlanTemplate {
  planCode: string;
  /** 模板卡上的短名（轻量 / 标准 / 旗舰） */
  label: string;
  planName: string;
  priceYuan: number;
  durationWeeks: number;
  totalCredits: number;
}

/** 三档模板：只预填编辑弹窗，点保存才写库（plan_code LITE4 / PRO4 / MAX4） */
export const PLAN_TEMPLATES: PlanTemplate[] = [
  { planCode: 'LITE4', label: '轻量', planName: '轻量版', priceYuan: 40, durationWeeks: 4, totalCredits: 4000 },
  { planCode: 'PRO4', label: '标准', planName: '标准版', priceYuan: 200, durationWeeks: 4, totalCredits: 20000 },
  { planCode: 'MAX4', label: '旗舰', planName: '旗舰版', priceYuan: 680, durationWeeks: 4, totalCredits: 68000 }
];

export interface EffectiveMultiplierResult {
  value: number;
  source: EffectiveFrom;
}

/** 生效倍率 = 模型（有值）> 厂商（有值）> 默认 K：只取一层，绝不相乘 */
export function resolveEffectiveMultiplier(
  modelMultiplier: number | null | undefined,
  providerMultiplier: number | null | undefined,
  defaultMultiplier: number
): EffectiveMultiplierResult {
  if (modelMultiplier != null) return { value: Number(modelMultiplier), source: 'MODEL' };
  if (providerMultiplier != null) return { value: Number(providerMultiplier), source: 'PROVIDER' };
  return { value: Number(defaultMultiplier), source: 'DEFAULT' };
}

/** 非负数四舍五入（ROUND_HALF_UP），与后端 BigDecimal HALF_UP 对齐 */
export function roundHalfUp(value: number): number {
  if (!Number.isFinite(value)) return 0;
  return Math.floor(value + 0.5);
}

/** 标准轮积分：一轮按输入 2 万 token + 输出 800 token（缓存折扣不计） */
export function standardRoundCredits(inputPerMillion: number, outputPerMillion: number): number {
  return roundHalfUp((Number(inputPerMillion || 0) * 20000 + Number(outputPerMillion || 0) * 800) / 1000000);
}

/** 积分价 = ROUND_HALF_UP(未取整成本 × 生效倍率 × 100)，三档分别取整 */
export function computeCreditPrice(cost: PricingCostVo | null | undefined, multiplier: number): PricingCreditPriceVo | null {
  if (!cost) return null;
  const input = roundHalfUp(Number(cost.input || 0) * multiplier * 100);
  const cachedInput = roundHalfUp(Number(cost.cachedInput || 0) * multiplier * 100);
  const output = roundHalfUp(Number(cost.output || 0) * multiplier * 100);
  return { input, cachedInput, output, roundCredits: standardRoundCredits(input, output) };
}

/** 按量折扣 = 整期价 × 100 ÷ 一期积分（与倍率无关；1.00 = 按量原价） */
export function computeDiscountRatio(priceYuan: number, totalCredits: number): number | null {
  if (!(priceYuan > 0) || !(totalCredits > 0)) return null;
  return (priceYuan * 100) / totalCredits;
}

export function formatDiscountRatio(ratio: number | string | null | undefined): string {
  const r = ratio == null || ratio === '' ? NaN : Number(ratio);
  if (!Number.isFinite(r) || r <= 0) return '—';
  if (Math.abs(r - 1) < 0.0005) return '按量原价';
  if (r < 1) {
    // 2026-12-31 D04：按量折扣小于原价时显示「9.1 折（91%）」，不再把百分比误当成折数
    const zhe = (r * 10).toFixed(1).replace(/\.0$/, '');
    return `${zhe} 折（${Math.round(r * 100)}%）`;
  }
  return `按量 ${r.toFixed(2)} 倍`;
}

export function formatDiscount(priceYuan: number, totalCredits: number): string {
  return formatDiscountRatio(computeDiscountRatio(priceYuan, totalCredits));
}

/** Kp = 整期价 × 100 × 倍率 ÷ 一期积分；利润 = 1 − 1/Kp */
export function computePlanProfit(priceYuan: number, totalCredits: number, multiplier: number): number | null {
  if (!(priceYuan > 0) || !(totalCredits > 0) || !(multiplier > 0)) return null;
  const kp = (priceYuan * 100 * multiplier) / totalCredits;
  if (!(kp > 0)) return null;
  return 1 - 1 / kp;
}

/** 利润等级：<0 红（不能发布）、0–20% 黄（需确认）、≥20% 绿（兼容后端 BigDecimal 字符串） */
export function profitLevelOf(floorProfit: number | string | null | undefined): ProfitLevel {
  const v = floorProfit == null || floorProfit === '' ? NaN : Number(floorProfit);
  if (!Number.isFinite(v)) return 'RED';
  if (v < 0) return 'RED';
  if (v < 0.2) return 'YELLOW';
  return 'GREEN';
}

export function profitLevelLabel(level: ProfitLevel, blocking = false): string {
  if (blocking || level === 'RED') return '不能发布';
  if (level === 'YELLOW') return '需确认';
  return '≥ 20%';
}

export interface PlanMetrics {
  discountRatio: number | null;
  discountLabel: string;
  weeklyCredits: number;
  windowCredits: number;
  windowHours: number;
  kpStd: number | null;
  referenceProfit: number | null;
  kpMin: number | null;
  floorProfit: number | null;
  profitLevel: ProfitLevel;
}

export interface PlanMetricsInput {
  priceYuan: number;
  totalCredits: number;
  durationWeeks?: number;
  defaultMultiplier: number;
  minMultiplier: number;
  windowHours?: number;
}

/** 套餐派生指标：折扣 / 每周上限 / 5h 窗口 / 参考利润 / 保底利润 / 等级 */
export function computePlanMetrics(input: PlanMetricsInput): PlanMetrics {
  const priceYuan = Number(input.priceYuan) || 0;
  const totalCredits = Number(input.totalCredits) || 0;
  const weeks = Number(input.durationWeeks) > 0 ? Number(input.durationWeeks) : 4;
  const windowHours = Number(input.windowHours) > 0 ? Number(input.windowHours) : 5;
  const weeklyCredits = totalCredits > 0 ? Math.ceil(totalCredits / weeks) : 0;
  const windowCredits = weeklyCredits > 0 ? Math.ceil(weeklyCredits * 0.2) : 0;
  const discountRatio = computeDiscountRatio(priceYuan, totalCredits);
  const kpStd = totalCredits > 0 ? (priceYuan * 100 * input.defaultMultiplier) / totalCredits : null;
  const kpMin = totalCredits > 0 ? (priceYuan * 100 * input.minMultiplier) / totalCredits : null;
  const referenceProfit = computePlanProfit(priceYuan, totalCredits, input.defaultMultiplier);
  const floorProfit = computePlanProfit(priceYuan, totalCredits, input.minMultiplier);
  return {
    discountRatio,
    discountLabel: formatDiscountRatio(discountRatio),
    weeklyCredits,
    windowCredits,
    windowHours,
    kpStd,
    referenceProfit,
    kpMin,
    floorProfit,
    profitLevel: profitLevelOf(floorProfit)
  };
}

export interface EquivalentCostResult {
  ratio: number;
  input: number;
  cachedInput: number;
  output: number;
}

/** 订阅等效成本：等效成本价 = 牌价 × (月费 ÷ 月额度)；缓存读缺省同输入；纯换算不写库 */
export function computeEquivalentCost(
  monthlyFee: number | null | undefined,
  monthlyQuota: number | null | undefined,
  listPrice: { input?: number | null; cachedInput?: number | null; output?: number | null } | null | undefined
): EquivalentCostResult | null {
  const fee = Number(monthlyFee);
  const quota = Number(monthlyQuota);
  if (!(fee > 0) || !(quota > 0) || !listPrice) return null;
  if (listPrice.input == null && listPrice.cachedInput == null && listPrice.output == null) return null;
  const ratio = fee / quota;
  const input = Number(listPrice.input ?? 0) * ratio;
  const cachedBase = listPrice.cachedInput == null ? listPrice.input ?? 0 : listPrice.cachedInput;
  const cachedInput = Number(cachedBase ?? 0) * ratio;
  const output = Number(listPrice.output ?? 0) * ratio;
  return { ratio, input, cachedInput, output };
}

export function formatPercentSmart(ratio: number | string | null | undefined): string {
  const r = ratio == null || ratio === '' ? NaN : Number(ratio);
  if (!Number.isFinite(r)) return '—';
  const pct = (r * 100).toFixed(2).replace(/\.?0+$/, '');
  return `${pct}%`;
}

export function formatMultiplier(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  return Number(value).toFixed(2);
}

export function formatThousands(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  return Math.round(Number(value)).toLocaleString('zh-CN');
}

export function formatCost2(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  return Number(value).toFixed(2);
}

/** 最多 4 位小数并去掉末尾 0（小计算器输出用） */
export function formatCostSmart(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  const text = Number(value)
    .toFixed(4)
    .replace(/\.?0+$/, '');
  return text === '-0' || text === '' ? '0' : text;
}

export function formatCostTriple(cost: PricingCostVo | null | undefined): string {
  if (!cost) return '—';
  return `${formatCost2(cost.input)} / ${formatCost2(cost.cachedInput)} / ${formatCost2(cost.output)}`;
}

export function formatCreditValue(price: PricingCreditPriceVo | null | undefined): string {
  if (!price) return '—';
  return `${formatThousands(price.input)} / ${formatThousands(price.cachedInput)} / ${formatThousands(price.output)}`;
}

export function formatProfitPct(profit: number | string | null | undefined): string {
  const v = profit == null || profit === '' ? NaN : Number(profit);
  if (!Number.isFinite(v)) return '—';
  return `${(v * 100).toFixed(1)}%`;
}

export function formatPlanPrice(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(Number(value))) return '—';
  const n = Number(value);
  return Number.isInteger(n) ? String(n) : String(Number(n.toFixed(2)));
}

export function formatDateTime(value: string | number | Date | null | undefined): string {
  if (value == null || value === '') return '—';
  const text = value instanceof Date ? String(value.getTime()) : String(value).trim();
  if (text === '') return '—';
  const d = new Date(/^\d+$/.test(text) ? Number(text) : text.includes('T') ? text : text.replace(' ', 'T'));
  if (Number.isNaN(d.getTime())) return text;
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export interface MultiplierDraftParse {
  empty: boolean;
  value: number | null;
  valid: boolean;
}

/** 倍率草稿：留空 = 继承（合法）；有值必须 ≥ 1 */
export function parseMultiplierDraft(raw: string | null | undefined): MultiplierDraftParse {
  const text = String(raw ?? '').trim();
  if (!text) return { empty: true, value: null, valid: true };
  const num = Number(text);
  if (!Number.isFinite(num) || num < 1) return { empty: false, value: null, valid: false };
  return { empty: false, value: num, valid: true };
}

/** 草稿相对初始值是否改动：空与有值互转算改动；数值相同不算改动 */
export function draftChanged(current: string | null | undefined, initial: string | null | undefined): boolean {
  const c = String(current ?? '').trim();
  const i = String(initial ?? '').trim();
  if (c === i) return false;
  if (c === '' || i === '') return true;
  const cn = Number(c);
  const inNum = Number(i);
  if (Number.isFinite(cn) && Number.isFinite(inNum)) return cn !== inNum;
  return true;
}

export function scopeLabel(scope?: string | null): string {
  const map: Record<string, string> = {
    DEFAULT: '默认倍率',
    PROVIDER: '厂商倍率',
    MODEL: '模型倍率',
    COST: '成本价',
    PLAN: '套餐',
    PUBLISH: '发布'
  };
  if (!scope) return '—';
  return map[scope] || String(scope);
}

export function scopeTargetText(item: { scope?: string | null; provider?: string | null; modelName?: string | null }): string {
  const base = scopeLabel(item.scope);
  const target = [item.provider, item.modelName].filter((x) => x != null && String(x).trim() !== '').join(' / ');
  return target ? `${target} · ${base}` : base;
}

/** 变更值展示：成本原始串 CNY|in|cached|out 转「in / cached / out」；对象取三项 */
export function formatChangeValue(value: unknown): string {
  if (value == null || value === '') return '—';
  if (typeof value === 'object') {
    const v = value as Partial<PricingCostVo>;
    if (v.input != null || v.cachedInput != null || v.output != null) {
      return `${formatCostSmart(v.input)} / ${formatCostSmart(v.cachedInput)} / ${formatCostSmart(v.output)}`;
    }
    return JSON.stringify(value);
  }
  const text = String(value).trim();
  if (!text) return '—';
  if (text.startsWith('CNY|')) {
    const parts = text.split('|');
    if (parts.length >= 4) {
      return `${formatCostSmart(Number(parts[1]))} / ${formatCostSmart(Number(parts[2]))} / ${formatCostSmart(Number(parts[3]))}`;
    }
  }
  return text;
}

export function sourceLabel(source: EffectiveFrom): string {
  if (source === 'MODEL') return '模型';
  if (source === 'PROVIDER') return '厂商';
  return '默认';
}

export function modeText(mode?: string | null): string {
  if (!mode) return '—';
  if (mode === 'FREE') return '免费';
  if (mode === 'TOKEN') return '按量';
  if (mode === 'PER_CALL') return '按次';
  return String(mode);
}

export function formatDiffPrice(
  mode: string | null | undefined,
  input: number | null | undefined,
  cachedInput: number | null | undefined,
  output: number | null | undefined
): string {
  if (mode === 'FREE') return '免费';
  if (input == null) return '—';
  return `${formatThousands(input)} / ${formatThousands(cachedInput ?? 0)} / ${formatThousands(output ?? 0)}`;
}

export function isFreeCost(cost: PricingCostVo | null | undefined): boolean {
  if (!cost) return false;
  return Number(cost.input) === 0 && Number(cost.cachedInput) === 0 && Number(cost.output) === 0;
}

export function grossMarginOf(multiplier: number): number {
  if (!(multiplier > 0)) return 0;
  return 1 - 1 / multiplier;
}

/** 分组是否有配置/自定义（默认展开）：已配置模型 / 自定义成本 / 厂商或模型倍率 / 有预约 */
export function providerHasCustom(provider: PricingProviderVo, pending: Array<{ provider?: string | null }> = []): boolean {
  if (provider.providerMultiplier != null) return true;
  if (provider.models.some((m) => m.configured || m.modelMultiplier != null || m.costSource === 'CUSTOM')) return true;
  return pending.some((p) => p.provider === provider.provider);
}

/* ---------------- 2026-12-31 定价优化（D01/D02/D04/D05/D12/D18/Q3）纯函数 ---------------- */

/** D05：倍率原始串（保留后端精度，如 1.666667）；显示层才用 formatMultiplier 保留两位 */
export function rawMultiplierText(value: number | string | null | undefined): string {
  if (value == null) return '';
  return String(value).trim();
}

export interface BatchCostRow {
  /** 原始文本行号（从 1 开始） */
  line: number;
  raw: string;
  provider: string;
  modelName: string;
  input: number;
  cachedInput: number;
  output: number;
  free: boolean;
  /** 非空 = 该行有错，不参与导入 */
  error: string;
}

const BATCH_COST_FORMAT = '格式应为 provider/model=输入,缓存读,输出 或 provider/model=free';

/**
 * D02：解析批量粘贴的成本文本。
 * 每行 `provider/model=输入,缓存读,输出` 或 `provider/model=free`；空行与 # 开头行忽略。
 * 错误行保留原始行号与原因，供预览表标红定位。
 */
export function parseBatchCostText(text: string | null | undefined): BatchCostRow[] {
  const source = String(text ?? '')
    .replace(/\r\n/g, '\n')
    .replace(/\r/g, '\n');
  const lines = source.split('\n');
  const rows: BatchCostRow[] = [];
  const seen = new Map<string, number>();
  for (let i = 0; i < lines.length; i++) {
    const trimmed = lines[i].trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const line = i + 1;
    const base: BatchCostRow = {
      line,
      raw: trimmed,
      provider: '',
      modelName: '',
      input: 0,
      cachedInput: 0,
      output: 0,
      free: false,
      error: ''
    };
    const eq = trimmed.indexOf('=');
    if (eq <= 0) {
      rows.push({ ...base, error: BATCH_COST_FORMAT });
      continue;
    }
    const key = trimmed.slice(0, eq).trim();
    const val = trimmed.slice(eq + 1).trim();
    const slash = key.indexOf('/');
    const provider = slash > 0 ? key.slice(0, slash).trim() : '';
    const modelName = slash > 0 ? key.slice(slash + 1).trim() : '';
    if (!provider || !modelName) {
      rows.push({ ...base, error: `缺少厂商或模型名：${BATCH_COST_FORMAT}` });
      continue;
    }
    const row: BatchCostRow = { ...base, provider, modelName };
    if (val.toLowerCase() === 'free') {
      row.free = true;
    } else {
      const parts = val
        .replace(/，/g, ',')
        .split(',')
        .map((p) => p.trim());
      if (parts.length !== 3 || parts.some((p) => p === '')) {
        rows.push({ ...row, error: '成本应为 3 个非负数字（输入,缓存读,输出）' });
        continue;
      }
      const nums = parts.map((p) => Number(p));
      if (nums.some((n) => !Number.isFinite(n) || n < 0)) {
        rows.push({ ...row, error: '成本必须为非负数字（输入,缓存读,输出）' });
        continue;
      }
      row.input = nums[0];
      row.cachedInput = nums[1];
      row.output = nums[2];
      row.free = nums.every((n) => n === 0);
    }
    const dupKey = `${row.provider.toUpperCase()}/${row.modelName}`;
    const prevLine = seen.get(dupKey);
    if (prevLine != null) {
      rows.push({ ...row, error: `与第 ${prevLine} 行重复` });
      continue;
    }
    seen.set(dupKey, line);
    rows.push(row);
  }
  return rows;
}

export interface MissingCostItem {
  provider: string;
  modelName: string;
}

export function isEnabledFlag(enabled: string | boolean | null | undefined): boolean {
  return enabled === '1' || enabled === true;
}

/** 在用模型（当前租户已配置）缺成本清单：configured=true 且生效成本为空 */
export function collectMissingCosts(overview: PricingOverviewData | null | undefined): MissingCostItem[] {
  if (!overview) return [];
  const out: MissingCostItem[] = [];
  for (const p of overview.providers || []) {
    for (const m of p.models || []) {
      if (m.configured && !m.cost) out.push({ provider: p.provider, modelName: m.modelName });
    }
  }
  return out;
}

export interface PricingHealthIssue {
  key: 'sellable-plans' | 'missing-costs' | 'pending-changes';
  badge: string;
  badgeClass: string;
  text: string;
  actionLabel: string;
}

/** D18：顶部体检条可操作项——无问题返回空数组（页面不渲染） */
export function buildHealthIssues(overview: PricingOverviewData | null | undefined): PricingHealthIssue[] {
  if (!overview) return [];
  const issues: PricingHealthIssue[] = [];
  const sellable = (overview.plans || []).filter((p) => p.kind === 'SUBSCRIBE' && isEnabledFlag(p.enabled));
  if (sellable.length === 0) {
    issues.push({
      key: 'sellable-plans',
      badge: '待配置',
      badgeClass: 'ui-pill--warn',
      text: '可售订阅数为 0：当前没有在售的订阅套餐，租户无法购买套餐',
      actionLabel: '去套餐区'
    });
  }
  const missing = collectMissingCosts(overview);
  if (missing.length > 0) {
    issues.push({
      key: 'missing-costs',
      badge: '待补成本',
      badgeClass: 'ui-pill--warn',
      text: `在用模型缺成本 ${missing.length} 个：改倍率不会生效，补齐成本或标记免费后才能发布`,
      actionLabel: '去补成本'
    });
  }
  const pending = (overview.pendingChanges || []).length;
  if (pending > 0) {
    issues.push({
      key: 'pending-changes',
      badge: '预约中',
      badgeClass: 'ui-pill--muted',
      text: `存在待处理预约 ${pending} 条：到点自动生效，可查看或取消`,
      actionLabel: '查看预约'
    });
  }
  return issues;
}

export interface PublishBlockedSource {
  blocked?: boolean | null;
  blockedReasons?: string[] | null;
  missingCosts?: MissingCostItem[] | null;
}

export interface PublishBlockedView {
  blocked: boolean;
  reasons: string[];
  missingCosts: MissingCostItem[];
}

/** Q3：publish 返回 blocked=true 的缺失清单；响应没带 missingCosts 时用 overview 已知缺成本清单回退 */
export function buildPublishBlockedView(
  result: PublishBlockedSource | null | undefined,
  fallbackMissing: MissingCostItem[] = []
): PublishBlockedView {
  if (!result || result.blocked !== true) return { blocked: false, reasons: [], missingCosts: [] };
  const reasons = (result.blockedReasons || []).map((r) => String(r ?? '').trim()).filter(Boolean);
  const fromResp = (result.missingCosts || [])
    .filter((m) => m && String(m.provider ?? '').trim() !== '' && String(m.modelName ?? '').trim() !== '')
    .map((m) => ({ provider: String(m.provider).trim(), modelName: String(m.modelName).trim() }));
  return { blocked: true, reasons, missingCosts: fromResp.length ? fromResp : fallbackMissing };
}

/**
 * Q3 保存前预检：预检请求失败（result=null）时按 overview 已知缺成本清单回退阻断，
 * 避免预检接口异常时把缺成本的倍率调整放行；旧后端无 blocked 字段（result 非空但没 blocked）不误拦。
 */
export function buildPrecheckBlockedView(
  result: PublishBlockedSource | null | undefined,
  fallbackMissing: MissingCostItem[] = []
): PublishBlockedView {
  const view = buildPublishBlockedView(result, fallbackMissing);
  if (view.blocked) return view;
  if (!result && fallbackMissing.length) {
    return { blocked: true, reasons: [], missingCosts: fallbackMissing };
  }
  return view;
}

export interface SaveFeedbackInput {
  scheduled?: boolean;
  effectiveAt?: string | null;
  tenants?: number;
  updated?: number;
  skipped?: number;
  failed?: number;
  warnings?: string[];
  missingCosts?: MissingCostItem[];
}

export interface SaveFeedback {
  successMessage: string | null;
  banner: { tone: 'warn' | 'danger'; title: string; items: string[] } | null;
}

/** D01：只有真正 updated>0 且 failed=0 才给绿色成功；0 生效 / 失败 / 有跳过项走常驻可关警告条 */
export function buildSaveFeedback(input: SaveFeedbackInput): SaveFeedback {
  if (input.scheduled) {
    return { successMessage: `已预约生效（${formatDateTime(input.effectiveAt)}）`, banner: null };
  }
  const tenants = Number(input.tenants || 0);
  const updated = Number(input.updated || 0);
  const skipped = Number(input.skipped || 0);
  const failed = Number(input.failed || 0);
  const warnings = (input.warnings || []).map((w) => String(w ?? '').trim()).filter(Boolean);
  const missingItems = (input.missingCosts || []).map((m) => `${m.provider} / ${m.modelName} 缺少成本价`);
  const items = Array.from(new Set([...warnings, ...missingItems]));
  if (failed > 0) {
    return {
      successMessage: null,
      banner: {
        tone: 'danger',
        title: `配置已保存，但有 ${failed} 个租户重算失败（更新 ${updated} 项，跳过 ${skipped} 项）`,
        items: items.length ? items : [`${failed} 个租户重算失败，请稍后重试或排查日志`]
      }
    };
  }
  if (updated <= 0) {
    return {
      successMessage: null,
      banner: {
        tone: 'warn',
        title: `配置已保存，但没有模型改价生效：重算 ${tenants} 个租户，更新 0 项${skipped ? `，跳过 ${skipped} 项` : ''}`,
        items: items.length ? items : skipped ? [`跳过 ${skipped} 项（缺成本价或未定价）`] : []
      }
    };
  }
  const successMessage = `已保存并发布：重算 ${tenants} 个租户，更新 ${updated} 项${skipped ? `，跳过 ${skipped} 项` : ''}`;
  if (skipped > 0 || items.length) {
    return {
      successMessage,
      banner: { tone: 'warn', title: `部分项已跳过（${skipped} 项），未生效项请补齐成本或标记免费`, items }
    };
  }
  return { successMessage, banner: null };
}

export interface RecomputeLike {
  tenants?: number;
  updated?: number;
  skipped?: number;
  failed?: number;
  failedTenants?: string[];
  warnings?: string[];
}

export interface RecomputeSummary {
  tenants: number;
  updated: number;
  skipped: number;
  failed: number;
  failedTenants: string[];
  warnings: string[];
}

/**
 * 一次保存多改（预览弹窗逐项 save）的结果合并：
 * 每次 save 后端的重算都是「全部租户」口径，直接累加会把 tenants/skipped/failed 成倍虚增；
 * 计数取最后一次带重算的响应（最新状态），失败租户与警告取并集去重。
 */
export function mergeRecomputeResults(results: Array<RecomputeLike | null | undefined>): RecomputeSummary {
  const sum: RecomputeSummary = { tenants: 0, updated: 0, skipped: 0, failed: 0, failedTenants: [], warnings: [] };
  for (const r of results || []) {
    if (!r) continue;
    if (r.tenants != null) sum.tenants = Number(r.tenants) || 0;
    if (r.updated != null) sum.updated = Number(r.updated) || 0;
    if (r.skipped != null) sum.skipped = Number(r.skipped) || 0;
    if (r.failed != null) sum.failed = Number(r.failed) || 0;
    for (const t of r.failedTenants || []) {
      const s = String(t ?? '').trim();
      if (s && !sum.failedTenants.includes(s)) sum.failedTenants.push(s);
    }
    for (const w of r.warnings || []) {
      const s = String(w ?? '').trim();
      if (s && !sum.warnings.includes(s)) sum.warnings.push(s);
    }
  }
  if (sum.failedTenants.length > sum.failed) sum.failed = sum.failedTenants.length;
  return sum;
}

/** Q3：本次保存是否含非成本项（倍率类）。只有纯补成本/标免费才允许在「发布被阻断」时保存 */
export function hasNonCostChange(items: Array<{ change?: { scope?: string | null } | null }>): boolean {
  return (items || []).some((it) => String(it?.change?.scope || '').trim().toUpperCase() !== 'COST');
}

/** Q3 保存前预检被阻断时的可读提示（带缺失清单摘要，直接显示在预览弹窗错误位，不落任何改动） */
export function publishPreBlockedMessage(view: PublishBlockedView | null | undefined): string {
  if (!view || !view.blocked) return '';
  const list = view.missingCosts || [];
  const detail = list.length
    ? `还有 ${list.length} 个在用模型缺成本价且未标免费（${list
        .slice(0, 3)
        .map((m) => `${m.provider} / ${m.modelName}`)
        .join('、')}${list.length > 3 ? ' 等' : ''}）`
    : view.reasons[0] || '存在阻止项';
  return `暂不能保存倍率调整：${detail}；请先补齐成本或标记免费后再保存`;
}

/** D12：从业务错误 / Axios 错误里解析错误码（业务码 / HTTP 状态 / 响应体 code） */
export function resolvePricingErrorCode(error: unknown): number {
  const e = error as any;
  for (const candidate of [e?.code, e?.response?.status, e?.response?.data?.code, e?.status]) {
    const n = Number(candidate);
    if (Number.isFinite(n) && n > 0) return n;
  }
  return 0;
}

export function isForbiddenError(error: unknown): boolean {
  return resolvePricingErrorCode(error) === 403;
}
</script>

<script setup lang="ts">
import { Search } from '@element-plus/icons-vue';
import { onBeforeRouteLeave } from 'vue-router';
import { checkPermi } from '@/utils/permission';
import {
  cancelPendingChange,
  changePricingPlanStatus,
  getPricingChangeLogs,
  getPricingOverview,
  previewPricingChange,
  publishCurrentTenant,
  savePricingChange,
  savePricingPlan,
  type PricingCenterOverviewVo,
  type PricingChangeBo,
  type PricingChangeLogVo,
  type PricingChangePreviewVo,
  type PricingChangeSaveBo,
  type PricingModelVo,
  type PricingPendingChangeVo,
  type PricingPlanSaveBo,
  type PricingPlanVo,
  type PricingPublishDiffVo
} from '@/api/pricing/center';

defineOptions({ name: 'PricingCenter' });

const overview = ref<PricingCenterOverviewVo | null>(null);
const loading = ref(true);
const loadError = ref('');
const loadErrorCode = ref(0);
const logs = ref<PricingChangeLogVo[]>([]);
const logsLoading = ref(false);
const logsError = ref('');
const searchKeyword = ref('');
const canManage = computed(() => checkPermi(['smartdock:pricing:manage']));

const loadErrorTitle = computed(() => `定价数据加载失败：${loadError.value || '请稍后重试'}`);
/** D12：后端 403 或 platformAdmin=false 统一走说明页（不显示原始错误 toast / 重试） */
const forbidden = computed(() => loadErrorCode.value === 403 || overview.value?.platformAdmin === false);

/* ---------------- 草稿与分组 ---------------- */
const defaultDraft = ref('');
const defaultInitial = ref('');
/** D05：未编辑时显示两位（1.67），内部草稿始终保留后端原始串（1.666667）用于比对与保存 */
const defaultTouched = ref(false);
const defaultDisplay = computed({
  get: () => {
    if (defaultTouched.value) return defaultDraft.value;
    const raw = String(defaultDraft.value ?? '').trim();
    return raw === '' ? '' : formatMultiplier(Number(raw));
  },
  set: (value: string) => {
    defaultTouched.value = true;
    defaultDraft.value = value;
  }
});
const providerDrafts = reactive<Record<string, string>>({});
const providerInitial = reactive<Record<string, string>>({});
const modelDrafts = reactive<Record<string, string>>({});
const modelInitial = reactive<Record<string, string>>({});
const collapsedGroups = reactive(new Set<string>());

const trimText = (value: unknown): string => String(value ?? '').trim();
const modelKey = (provider: string, modelName: string): string => `${provider}\u0001${modelName}`;

const isGroupOpen = (provider: string): boolean => !!searchKeyword.value.trim() || !collapsedGroups.has(provider);
const toggleGroup = (provider: string): void => {
  if (collapsedGroups.has(provider)) collapsedGroups.delete(provider);
  else collapsedGroups.add(provider);
};

const applyOverview = (data: PricingCenterOverviewVo): void => {
  overview.value = data;
  // D05：初始值保留后端原始串（如 1.666667），显示层才用 formatMultiplier 两位
  defaultInitial.value = rawMultiplierText(data.defaultMultiplier);
  defaultDraft.value = defaultInitial.value;
  defaultTouched.value = false;
  for (const key of Object.keys(providerDrafts)) delete providerDrafts[key];
  for (const key of Object.keys(providerInitial)) delete providerInitial[key];
  for (const key of Object.keys(modelDrafts)) delete modelDrafts[key];
  for (const key of Object.keys(modelInitial)) delete modelInitial[key];
  for (const p of data.providers || []) {
    providerInitial[p.provider] = p.providerMultiplier == null ? '' : String(p.providerMultiplier);
    providerDrafts[p.provider] = providerInitial[p.provider];
    for (const m of p.models || []) {
      const key = modelKey(p.provider, m.modelName);
      modelInitial[key] = m.modelMultiplier == null ? '' : String(m.modelMultiplier);
      modelDrafts[key] = modelInitial[key];
    }
  }
  collapsedGroups.clear();
  for (const p of data.providers || []) {
    if (!providerHasCustom(p, data.pendingChanges || [])) collapsedGroups.add(p.provider);
  }
};

const loadOverview = async (): Promise<void> => {
  loading.value = true;
  loadError.value = '';
  loadErrorCode.value = 0;
  try {
    const res: any = await getPricingOverview();
    const data: PricingCenterOverviewVo = res?.data ?? res;
    applyOverview(data);
  } catch (e: any) {
    loadErrorCode.value = resolvePricingErrorCode(e);
    loadError.value = e?.msg || e?.message || '请稍后重试';
  } finally {
    loading.value = false;
  }
};

const loadLogs = async (): Promise<void> => {
  logsLoading.value = true;
  logsError.value = '';
  try {
    const res: any = await getPricingChangeLogs(20);
    const data = res?.data ?? res;
    logs.value = Array.isArray(data) ? data : data?.rows || [];
  } catch (e: any) {
    // D12：403 交给说明页，不在变更记录区再报一次错
    if (!isForbiddenError(e)) logsError.value = e?.msg || e?.message || '请稍后重试';
  } finally {
    logsLoading.value = false;
  }
};

const reloadAll = async (): Promise<void> => {
  await Promise.all([loadOverview(), loadLogs()]);
};

/* ---------------- 本地实时计算（草稿优先，保存前即可看到生效倍率与积分价） ---------------- */
const localDefaultK = computed(() => {
  const parsed = parseMultiplierDraft(defaultDraft.value);
  if (parsed.valid && !parsed.empty && parsed.value != null) return parsed.value;
  return Number(overview.value?.defaultMultiplier) || 1.666667;
});

const providerDraftValue = (p: PricingProviderVo): number | null => {
  const parsed = parseMultiplierDraft(trimText(providerDrafts[p.provider]));
  if (parsed.empty) return null;
  if (parsed.valid && parsed.value != null) return parsed.value;
  return p.providerMultiplier == null ? null : Number(p.providerMultiplier);
};

const providerEffective = (p: PricingProviderVo): EffectiveMultiplierResult => {
  const pv = providerDraftValue(p);
  if (pv != null) return { value: pv, source: 'PROVIDER' };
  return { value: localDefaultK.value, source: 'DEFAULT' };
};

const modelDraftValue = (p: PricingProviderVo, m: PricingModelVo): number | null => {
  const parsed = parseMultiplierDraft(trimText(modelDrafts[modelKey(p.provider, m.modelName)]));
  if (parsed.empty) return null;
  if (parsed.valid && parsed.value != null) return parsed.value;
  return m.modelMultiplier == null ? null : Number(m.modelMultiplier);
};

const effectiveOf = (p: PricingProviderVo, m: PricingModelVo): EffectiveMultiplierResult =>
  resolveEffectiveMultiplier(modelDraftValue(p, m), providerDraftValue(p), localDefaultK.value);

const localCreditPrice = (p: PricingProviderVo, m: PricingModelVo): PricingCreditPriceVo | null => {
  if (!m.cost) return null;
  return computeCreditPrice(m.cost, effectiveOf(p, m).value);
};

const modelInheritPlaceholder = (p: PricingProviderVo): string => {
  const pv = providerDraftValue(p);
  return pv != null ? `继承厂商 ${formatMultiplier(pv)}` : `继承默认 ${formatMultiplier(localDefaultK.value)}`;
};

const clearProviderDraft = (provider: string): void => {
  providerDrafts[provider] = '';
};
const clearModelDraft = (provider: string, modelName: string): void => {
  modelDrafts[modelKey(provider, modelName)] = '';
};

const sourcePillClass = (source: EffectiveFrom): string => {
  if (source === 'MODEL') return 'ui-pill--warn';
  if (source === 'PROVIDER') return '';
  return 'ui-pill--muted';
};

const marginHintPct = computed(() => Math.round(grossMarginOf(localDefaultK.value) * 100));

const minEffectiveInfo = computed(() => {
  const ov = overview.value;
  if (!ov) return { value: 0, text: '' };
  if (ov.minMultiplierFallback) {
    return { value: ov.defaultMultiplier, text: ov.minMultiplierHint || '无正成本模型，回退默认 K' };
  }
  const target = Number(ov.minEffectiveMultiplier);
  let hit: { provider: string; modelName: string } | null = null;
  for (const p of ov.providers || []) {
    for (const m of p.models || []) {
      const c = m.cost;
      const positive = c != null && (c.input > 0 || c.cachedInput > 0 || c.output > 0);
      if (positive && Math.abs(Number(m.effectiveMultiplier) - target) < 0.0005) {
        hit = { provider: p.label || p.provider, modelName: m.modelName };
        break;
      }
    }
    if (hit) break;
  }
  return { value: target, text: ov.minMultiplierHint || (hit ? `来自 ${hit.provider} / ${hit.modelName}` : '来自当前生效倍率') };
});

const filteredProviders = computed<PricingProviderVo[]>(() => {
  const ov = overview.value;
  if (!ov) return [];
  const kw = searchKeyword.value.trim().toLowerCase();
  if (!kw) return ov.providers || [];
  return (ov.providers || [])
    .map((p) => ({
      ...p,
      models: (p.models || []).filter((m) => `${m.modelName} ${m.displayName || ''}`.toLowerCase().includes(kw))
    }))
    .filter((p) => p.models.length > 0);
});

/* ---------------- 草稿改动清单 / 保存预览 ---------------- */
interface DirtyEntry {
  key: string;
  label: string;
  oldText: string;
  newText: string;
  change: PricingChangeBo;
  error?: string;
}

const dirtyEntries = computed<DirtyEntry[]>(() => {
  const ov = overview.value;
  if (!ov) return [];
  const list: DirtyEntry[] = [];

  const defaultRaw = trimText(defaultDraft.value);
  let defaultDirty = false;
  if (defaultRaw !== defaultInitial.value) {
    const num = Number(defaultRaw);
    defaultDirty = !(Number.isFinite(num) && Math.abs(num - Number(ov.defaultMultiplier)) < 1e-9);
  }
  if (defaultDirty) {
    const parsed = parseMultiplierDraft(defaultRaw);
    list.push({
      key: 'DEFAULT',
      label: '默认倍率 K',
      oldText: formatMultiplier(ov.defaultMultiplier),
      newText: parsed.valid && parsed.value != null ? formatMultiplier(parsed.value) : defaultRaw || '—',
      change: { scope: 'DEFAULT', newMultiplier: parsed.value },
      error: parsed.valid && !parsed.empty ? undefined : '默认倍率 K 必须 ≥ 1'
    });
  }

  for (const p of ov.providers || []) {
    const pRaw = trimText(providerDrafts[p.provider]);
    if (draftChanged(pRaw, providerInitial[p.provider])) {
      const parsed = parseMultiplierDraft(pRaw);
      const inheritText = `继承默认 ${formatMultiplier(ov.defaultMultiplier)}`;
      list.push({
        key: `PROVIDER\u0001${p.provider}`,
        label: `${p.label || p.provider} · 厂商倍率`,
        oldText: p.providerMultiplier != null ? formatMultiplier(p.providerMultiplier) : inheritText,
        newText: parsed.empty ? `恢复${inheritText}` : parsed.valid && parsed.value != null ? formatMultiplier(parsed.value) : pRaw,
        change: { scope: 'PROVIDER', provider: p.provider, newMultiplier: parsed.empty ? null : parsed.value },
        error: parsed.valid ? undefined : '厂商倍率必须 ≥ 1'
      });
    }
    for (const m of p.models || []) {
      const key = modelKey(p.provider, m.modelName);
      const raw = trimText(modelDrafts[key]);
      if (draftChanged(raw, modelInitial[key])) {
        const parsed = parseMultiplierDraft(raw);
        const inheritText = modelInheritPlaceholder(p);
        list.push({
          key: `MODEL\u0001${p.provider}\u0001${m.modelName}`,
          label: `${p.provider} / ${m.modelName} · 模型倍率`,
          oldText: m.modelMultiplier != null ? formatMultiplier(m.modelMultiplier) : inheritText,
          newText: parsed.empty ? `恢复${inheritText}` : parsed.valid && parsed.value != null ? formatMultiplier(parsed.value) : raw,
          change: { scope: 'MODEL', provider: p.provider, modelName: m.modelName, newMultiplier: parsed.empty ? null : parsed.value },
          error: parsed.valid ? undefined : '模型倍率必须 ≥ 1'
        });
      }
    }
  }
  return list;
});
const hasDirtyEdits = computed(() => dirtyEntries.value.length > 0);

/* ---------------- 2026-12-31 定价优化状态：体检条 / 保存结果条 / 发布阻断 ---------------- */
const saveBanner = ref<{ tone: 'warn' | 'danger'; title: string; items: string[] } | null>(null);
const publishBlocked = ref<PublishBlockedView | null>(null);
const missingCostModels = computed(() => collectMissingCosts(overview.value));
const healthIssues = computed(() => buildHealthIssues(overview.value));
const publishBlockedTitle = computed(() => {
  const blocked = publishBlocked.value;
  if (!blocked) return '';
  if (blocked.missingCosts.length) {
    return `配置已保存，但发布被拦截：还有 ${blocked.missingCosts.length} 个在用模型缺成本价，暂不能发布`;
  }
  return `配置已保存，但发布被拦截：${blocked.reasons[0] || '存在阻止项'}`;
});

interface PreviewItem {
  change: PricingChangeBo;
  preview: PricingChangePreviewVo;
  label: string;
  oldText: string;
  newText: string;
}

const previewDialog = reactive({
  visible: false,
  items: [] as PreviewItem[],
  effectiveMode: 'now' as 'now' | 'schedule',
  effectiveAt: '',
  reason: '',
  confirmLowMargin: false,
  saving: false,
  fromCost: false,
  error: ''
});

const previewLoading = ref(false);
const blockedReasonList = (preview: PricingChangePreviewVo): string[] => {
  if (preview.blockedReasons && preview.blockedReasons.length) return preview.blockedReasons;
  return ['存在阻止项，不能保存'];
};
const pendingConflictText = (value: string | null | undefined): string => {
  if (!value) return '';
  return String(value);
};
const previewBlocked = computed(() => previewDialog.items.some((i) => i.preview.blocked));
const previewNeedsConfirm = computed(() => previewDialog.items.some((i) => i.preview.requiresLowMarginConfirm));
const previewScheduleState = computed(() => {
  if (previewDialog.effectiveMode === 'now') return { valid: true, iso: null as string | null };
  const raw = previewDialog.effectiveAt;
  if (!raw) return { valid: false, iso: null };
  const t = new Date(raw).getTime();
  if (!Number.isFinite(t) || t <= Date.now()) return { valid: false, iso: null };
  return { valid: true, iso: raw };
});
const previewCanConfirm = computed(() => {
  if (!previewDialog.items.length || previewDialog.saving) return false;
  if (previewBlocked.value) return false;
  if (previewNeedsConfirm.value && !previewDialog.confirmLowMargin) return false;
  if (!previewDialog.reason.trim()) return false;
  if (!previewScheduleState.value.valid) return false;
  return true;
});

const openPreviewDialog = (
  items: PreviewItem[],
  opts: { fromCost: boolean; effectiveMode: 'now' | 'schedule'; effectiveAt: string; reason: string }
): void => {
  previewDialog.items = items;
  previewDialog.fromCost = opts.fromCost;
  previewDialog.effectiveMode = opts.effectiveMode;
  previewDialog.effectiveAt = opts.effectiveAt;
  previewDialog.reason = opts.reason;
  previewDialog.confirmLowMargin = false;
  previewDialog.error = '';
  previewDialog.visible = true;
};

const openMultiplierPreview = async (): Promise<void> => {
  if (!canManage.value) return;
  const entries = dirtyEntries.value;
  if (!entries.length) return;
  const invalid = entries.find((e) => e.error);
  if (invalid) {
    ElMessage.warning(invalid.error || '倍率不合法');
    return;
  }
  previewLoading.value = true;
  try {
    const items: PreviewItem[] = [];
    for (const entry of entries) {
      const payload: PricingChangeBo = { ...entry.change, effectiveAt: null, reason: '预览' };
      const res: any = await previewPricingChange(payload);
      const preview: PricingChangePreviewVo = res?.data ?? res;
      items.push({ change: entry.change, preview, label: entry.label, oldText: entry.oldText, newText: entry.newText });
    }
    openPreviewDialog(items, { fromCost: false, effectiveMode: 'now', effectiveAt: '', reason: '' });
  } catch {
    /* 请求层已提示错误 */
  } finally {
    previewLoading.value = false;
  }
};

const confirmPreviewSave = async (): Promise<void> => {
  if (!previewCanConfirm.value) return;
  previewDialog.saving = true;
  previewDialog.error = '';
  saveBanner.value = null;
  publishBlocked.value = null;
  let appliedCount = 0;
  try {
    const reason = previewDialog.reason.trim();
    const effectiveAt = previewScheduleState.value.iso;
    const confirmLowMargin = previewNeedsConfirm.value ? previewDialog.confirmLowMargin : false;
    // Q3 保存前硬闸：倍率类改动在「还有在用模型缺成本价且未标免费」时不得保存（只拦不落库）；
    // 纯补成本/标免费仍允许保存，保存后再预检展示剩余缺失清单
    if (!effectiveAt && hasNonCostChange(previewDialog.items)) {
      let preCheck: PricingPublishDiffVo | null = null;
      try {
        const checkRes: any = await publishCurrentTenant(false);
        preCheck = (checkRes?.data ?? checkRes ?? null) as PricingPublishDiffVo | null;
      } catch {
        preCheck = null;
      }
      const earlyBlocked = buildPrecheckBlockedView(preCheck, collectMissingCosts(overview.value));
      if (earlyBlocked.blocked) {
        previewDialog.error = publishPreBlockedMessage(earlyBlocked);
        return;
      }
    }
    const results: Array<{ recompute?: RecomputeLike | null }> = [];
    for (const item of previewDialog.items) {
      const payload: PricingChangeSaveBo = {
        ...item.change,
        effectiveAt,
        reason,
        confirmLowMargin
      };
      const res: any = await savePricingChange(payload);
      appliedCount += 1;
      results.push(res?.data ?? res ?? {});
    }
    const summary = mergeRecomputeResults(results.map((r) => r.recompute ?? null));
    // Q3：立即生效保存后调 publish 预览（confirm=false，不落库）确认当前租户是否被缺成本阻断发布；
    // 预检失败不阻断保存结果展示，回退到 save 重算结果。
    let publishCheck: PricingPublishDiffVo | null = null;
    if (!effectiveAt) {
      try {
        const checkRes: any = await publishCurrentTenant(false);
        publishCheck = (checkRes?.data ?? checkRes ?? null) as PricingPublishDiffVo | null;
      } catch {
        publishCheck = null;
      }
    }
    previewDialog.visible = false;
    if (previewDialog.fromCost) costDialog.visible = false;
    await reloadAll();
    const missingCosts = collectMissingCosts(overview.value);
    const blockedView = buildPublishBlockedView(publishCheck, missingCosts);
    const feedback = buildSaveFeedback({
      scheduled: !!effectiveAt,
      effectiveAt,
      tenants: summary.tenants,
      updated: summary.updated,
      skipped: summary.skipped,
      failed: summary.failed,
      warnings: summary.warnings,
      missingCosts
    });
    if (blockedView.blocked) {
      // 发布被拦截：不弹绿色成功，常驻展示缺失清单 + 去补成本
      publishBlocked.value = blockedView;
      saveBanner.value = summary.failed > 0 ? feedback.banner : null;
    } else {
      publishBlocked.value = null;
      if (feedback.successMessage) ElMessage.success(feedback.successMessage);
      saveBanner.value = feedback.banner;
    }
  } catch (e: any) {
    const msg = e?.msg || e?.message || '保存失败，请稍后再试';
    if (appliedCount > 0) {
      previewDialog.error = `前 ${appliedCount} 项已生效，第 ${appliedCount + 1} 项保存失败：${msg}`;
      await reloadAll();
    } else {
      previewDialog.error = msg;
    }
  } finally {
    previewDialog.saving = false;
  }
};

/* ---------------- 改成本价弹窗 ---------------- */
const costDialog = reactive({
  visible: false,
  provider: '',
  modelName: '',
  displayName: '',
  referenceCost: null as PricingCostVo | null,
  oldCostText: '—',
  cost: { input: 0, cachedInput: 0, output: 0 },
  effectiveMode: 'now' as 'now' | 'schedule',
  effectiveAt: '',
  reason: '',
  previewing: false,
  batchOpen: false,
  batchText: '',
  batchImporting: false,
  batchError: '',
  calc: {
    fee: null as number | null,
    quota: null as number | null,
    listInput: null as number | null,
    listCached: null as number | null,
    listOutput: null as number | null
  }
});

const openCostDialog = (p: PricingProviderVo, m: PricingModelVo, batchOpen = false): void => {
  costDialog.provider = p.provider;
  costDialog.modelName = m.modelName;
  costDialog.displayName = m.displayName || m.modelName;
  costDialog.referenceCost = m.referenceCost ? { ...m.referenceCost } : null;
  costDialog.oldCostText = m.cost ? formatCostTriple(m.cost) : '无（未设置成本价）';
  const init = m.cost || m.referenceCost || { input: 0, cachedInput: 0, output: 0 };
  costDialog.cost = { input: Number(init.input || 0), cachedInput: Number(init.cachedInput || 0), output: Number(init.output || 0) };
  costDialog.effectiveMode = 'now';
  costDialog.effectiveAt = '';
  costDialog.reason = '';
  costDialog.batchOpen = batchOpen;
  costDialog.batchText = '';
  costDialog.batchImporting = false;
  costDialog.batchError = '';
  costDialog.calc = { fee: null, quota: null, listInput: null, listCached: null, listOutput: null };
  costDialog.visible = true;
};

const adoptReferenceCost = (): void => {
  const ref = costDialog.referenceCost;
  if (!ref) return;
  costDialog.cost = { input: Number(ref.input), cachedInput: Number(ref.cachedInput), output: Number(ref.output) };
};

const calcResult = computed(() =>
  computeEquivalentCost(costDialog.calc.fee, costDialog.calc.quota, {
    input: costDialog.calc.listInput,
    cachedInput: costDialog.calc.listCached,
    output: costDialog.calc.listOutput
  })
);

const validateCostTiming = (): { reason: string; effectiveAt: string | null } | null => {
  const reason = costDialog.reason.trim();
  if (!reason) {
    ElMessage.warning('请填写调整原因（写入变更记录）');
    return null;
  }
  let effectiveAt: string | null = null;
  if (costDialog.effectiveMode === 'schedule') {
    if (!costDialog.effectiveAt) {
      ElMessage.warning('请选择预约生效时间');
      return null;
    }
    const t = new Date(costDialog.effectiveAt).getTime();
    if (!Number.isFinite(t) || t <= Date.now()) {
      ElMessage.warning('预约生效时间必须晚于当前时间');
      return null;
    }
    effectiveAt = costDialog.effectiveAt;
  }
  return { reason, effectiveAt };
};

const onCostPreview = async (): Promise<void> => {
  const values = [Number(costDialog.cost.input), Number(costDialog.cost.cachedInput), Number(costDialog.cost.output)];
  if (values.some((v) => !Number.isFinite(v) || v < 0)) {
    ElMessage.warning('成本价必须为非负数字');
    return;
  }
  const timing = validateCostTiming();
  if (!timing) return;
  const change: PricingChangeBo = {
    scope: 'COST',
    provider: costDialog.provider,
    modelName: costDialog.modelName,
    newCost: { input: values[0], cachedInput: values[1], output: values[2] },
    effectiveAt: timing.effectiveAt,
    reason: timing.reason
  };
  costDialog.previewing = true;
  try {
    const res: any = await previewPricingChange(change);
    const preview: PricingChangePreviewVo = res?.data ?? res;
    openPreviewDialog(
      [
        {
          change,
          preview,
          label: `${costDialog.provider} / ${costDialog.modelName} · 成本价`,
          oldText: costDialog.oldCostText,
          newText: formatCostTriple(change.newCost)
        }
      ],
      {
        fromCost: true,
        effectiveMode: costDialog.effectiveMode,
        effectiveAt: costDialog.effectiveAt,
        reason: timing.reason
      }
    );
  } catch {
    /* 请求层已提示错误 */
  } finally {
    costDialog.previewing = false;
  }
};

/* ---------------- D02：批量粘贴成本 / 逐行标记免费 ---------------- */
const batchRows = computed<BatchCostRow[]>(() => parseBatchCostText(costDialog.batchText));
const batchErrorCount = computed(() => batchRows.value.filter((r) => !!r.error).length);
const batchValidCount = computed(() => batchRows.value.filter((r) => !r.error).length);
const batchCanImport = computed(() => !costDialog.batchImporting && batchValidCount.value > 0 && batchErrorCount.value === 0);

const toggleBatchPaste = (): void => {
  costDialog.batchOpen = !costDialog.batchOpen;
  costDialog.batchError = '';
};

const oldCostTextOf = (provider: string, modelName: string): string => {
  const p = (overview.value?.providers || []).find((x) => x.provider === provider);
  const m = p?.models?.find((x) => x.modelName === modelName);
  return m?.cost ? formatCostTriple(m.cost) : '无（未设置成本价）';
};

const onBatchImport = async (): Promise<void> => {
  if (!batchCanImport.value) return;
  const timing = validateCostTiming();
  if (!timing) return;
  costDialog.batchImporting = true;
  costDialog.batchError = '';
  try {
    const items: PreviewItem[] = [];
    for (const row of batchRows.value) {
      if (row.error) continue;
      const change: PricingChangeBo = {
        scope: 'COST',
        provider: row.provider,
        modelName: row.modelName,
        newCost: { input: row.input, cachedInput: row.cachedInput, output: row.output },
        effectiveAt: timing.effectiveAt,
        reason: timing.reason
      };
      const res: any = await previewPricingChange(change);
      const preview: PricingChangePreviewVo = res?.data ?? res;
      items.push({
        change,
        preview,
        label: `${row.provider} / ${row.modelName} · 成本价`,
        oldText: oldCostTextOf(row.provider, row.modelName),
        newText: formatCostTriple(change.newCost)
      });
    }
    openPreviewDialog(items, {
      fromCost: true,
      effectiveMode: costDialog.effectiveMode,
      effectiveAt: costDialog.effectiveAt,
      reason: timing.reason
    });
  } catch (e: any) {
    costDialog.batchError = e?.msg || e?.message || '批量预览失败，请稍后重试';
  } finally {
    costDialog.batchImporting = false;
  }
};

const markFreeKey = ref('');
const onMarkFree = async (p: PricingProviderVo, m: PricingModelVo): Promise<void> => {
  if (!canManage.value || markFreeKey.value) return;
  markFreeKey.value = modelKey(p.provider, m.modelName);
  try {
    const change: PricingChangeBo = {
      scope: 'COST',
      provider: p.provider,
      modelName: m.modelName,
      newCost: { input: 0, cachedInput: 0, output: 0 },
      effectiveAt: null,
      reason: '标记免费（成本 0）'
    };
    const res: any = await previewPricingChange(change);
    const preview: PricingChangePreviewVo = res?.data ?? res;
    openPreviewDialog(
      [
        {
          change,
          preview,
          label: `${p.provider} / ${m.modelName} · 成本价`,
          oldText: m.cost ? formatCostTriple(m.cost) : '无（未设置成本价）',
          newText: formatCostTriple(change.newCost)
        }
      ],
      {
        fromCost: false,
        effectiveMode: 'now',
        effectiveAt: '',
        reason: '标记免费（成本 0）'
      }
    );
  } catch {
    /* 请求层已提示错误 */
  } finally {
    markFreeKey.value = '';
  }
};

/* ---------------- D18 体检条跳转 / Q3 去补成本 ---------------- */
const scrollToId = (id: string): void => {
  if (typeof document === 'undefined') return;
  document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
};

const jumpToMissingCost = (): void => {
  const first = missingCostModels.value[0];
  if (first) {
    searchKeyword.value = '';
    const p = (overview.value?.providers || []).find((x) => x.provider === first.provider);
    if (p) collapsedGroups.delete(p.provider);
  }
  scrollToId('pricing-models-card');
};

const openBatchCostDialog = (): void => {
  const missing = publishBlocked.value?.missingCosts?.length ? publishBlocked.value.missingCosts : missingCostModels.value;
  const first = missing[0];
  const providers = overview.value?.providers || [];
  let hitProvider: PricingProviderVo | undefined;
  let hitModel: PricingModelVo | undefined;
  if (first) {
    hitProvider = providers.find((x) => x.provider === first.provider);
    hitModel = hitProvider?.models?.find((x) => x.modelName === first.modelName);
  }
  if (!hitProvider || !hitModel) {
    for (const candidate of providers) {
      if (candidate.models && candidate.models.length) {
        hitProvider = candidate;
        hitModel = candidate.models[0];
        break;
      }
    }
  }
  if (hitProvider && hitModel) {
    openCostDialog(hitProvider, hitModel, true);
    return;
  }
  ElMessage.warning('暂无可录入的模型，请刷新后重试');
};

const goFixCosts = (): void => {
  if (canManage.value) {
    openBatchCostDialog();
    return;
  }
  jumpToMissingCost();
};

const onHealthAction = (key: PricingHealthIssue['key']): void => {
  if (key === 'sellable-plans') {
    scrollToId('pricing-plans-card');
    return;
  }
  if (key === 'missing-costs') {
    jumpToMissingCost();
    return;
  }
  scrollToId('pricing-pending-block');
};

/* ---------------- 待生效预约 ---------------- */
const cancellingKey = ref('');
const pendingKey = (p: PricingPendingChangeVo): string => `${p.scope}|${p.provider || ''}|${p.modelName || ''}`;
const onCancelPending = async (p: PricingPendingChangeVo): Promise<void> => {
  try {
    await ElMessageBox.confirm(`确认取消「${scopeTargetText(p)}」的预约生效？`, '取消预约', {
      type: 'warning',
      confirmButtonText: '取消预约',
      cancelButtonText: '保留'
    });
  } catch {
    return;
  }
  cancellingKey.value = pendingKey(p);
  try {
    await cancelPendingChange({ scope: p.scope, provider: p.provider ?? undefined, modelName: p.modelName ?? undefined });
    ElMessage.success('已取消预约');
    await reloadAll();
  } catch {
    /* 请求层已提示错误 */
  } finally {
    cancellingKey.value = '';
  }
};

/* ---------------- 套餐区 ---------------- */
const subscribePlans = computed<PricingPlanVo[]>(() =>
  (overview.value?.plans || []).filter((p) => p.kind === 'SUBSCRIBE')
);
const isPlanEnabled = (enabled: string | boolean | null | undefined): boolean => isEnabledFlag(enabled);
const profitPillClass = (level: ProfitLevel): string => {
  if (level === 'RED') return 'ui-pill--neg';
  if (level === 'YELLOW') return 'ui-pill--warn';
  return 'ui-pill--pos';
};

interface PlanForm {
  id?: number;
  planCode: string;
  planName: string;
  priceYuan: number;
  durationWeeks: number;
  totalCredits: number;
}

const planDialog = reactive({
  visible: false,
  saving: false,
  isNew: false,
  original: null as PricingPlanVo | null,
  form: { planCode: '', planName: '', priceYuan: 0, durationWeeks: 4, totalCredits: 0 } as PlanForm,
  confirmLowMargin: false,
  confirmExisting: false,
  error: ''
});

const planDefaultK = computed(() => overview.value?.defaultMultiplier || 1.666667);
const planMinK = computed(() => {
  const ov = overview.value;
  if (!ov) return planDefaultK.value;
  return ov.minMultiplierFallback ? ov.defaultMultiplier : ov.minEffectiveMultiplier;
});

const openPlanEdit = (p: PricingPlanVo): void => {
  const total = Number(p.totalCredits) > 0 ? Number(p.totalCredits) : Number(p.weeklyCredits || 0) * Number(p.durationWeeks || 0);
  planDialog.isNew = false;
  planDialog.original = p;
  planDialog.form = {
    id: p.id,
    planCode: p.planCode,
    planName: p.planName,
    priceYuan: Number(p.priceYuan),
    durationWeeks: Number(p.durationWeeks) || 4,
    totalCredits: total
  };
  planDialog.confirmLowMargin = false;
  planDialog.confirmExisting = false;
  planDialog.error = '';
  planDialog.visible = true;
};

const applyTemplate = (tpl: PlanTemplate): void => {
  const existing = (overview.value?.plans || []).find((p) => p.kind === 'SUBSCRIBE' && p.planCode === tpl.planCode);
  if (existing) {
    openPlanEdit(existing);
    return;
  }
  planDialog.isNew = true;
  planDialog.original = null;
  planDialog.form = {
    id: undefined,
    planCode: tpl.planCode,
    planName: tpl.planName,
    priceYuan: tpl.priceYuan,
    durationWeeks: tpl.durationWeeks,
    totalCredits: tpl.totalCredits
  };
  planDialog.confirmLowMargin = false;
  planDialog.confirmExisting = false;
  planDialog.error = '';
  planDialog.visible = true;
};

const planMetrics = computed(() =>
  computePlanMetrics({
    priceYuan: Number(planDialog.form.priceYuan) || 0,
    totalCredits: Number(planDialog.form.totalCredits) || 0,
    durationWeeks: Number(planDialog.form.durationWeeks) || 4,
    defaultMultiplier: planDefaultK.value,
    minMultiplier: planMinK.value
  })
);

const planActiveSubscribers = computed(() => Number(planDialog.original?.activeSubscribers || 0));
const planTermsChanged = computed(() => {
  const o = planDialog.original;
  if (!o) return false;
  return (
    Number(o.priceYuan) !== Number(planDialog.form.priceYuan) ||
    Number(o.totalCredits) !== Number(planDialog.form.totalCredits) ||
    Number(o.durationWeeks) !== Number(planDialog.form.durationWeeks)
  );
});
const planBlocked = computed(() => planMetrics.value.floorProfit == null || planMetrics.value.floorProfit < 0);
const planNeedsLowMargin = computed(() => !planBlocked.value && planMetrics.value.profitLevel === 'YELLOW');

const planCanSave = computed(() => {
  if (planDialog.saving) return false;
  const f = planDialog.form;
  if (!f.planCode || !f.planName) return false;
  if (!(Number(f.priceYuan) > 0) || !(Number(f.totalCredits) > 0) || !(Number(f.durationWeeks) > 0)) return false;
  if (planBlocked.value) return false;
  if (planNeedsLowMargin.value && !planDialog.confirmLowMargin) return false;
  if (planActiveSubscribers.value > 0 && planTermsChanged.value && !planDialog.confirmExisting) return false;
  return true;
});

const onSavePlan = async (): Promise<void> => {
  if (!planCanSave.value) return;
  planDialog.saving = true;
  planDialog.error = '';
  try {
    const f = planDialog.form;
    const m = planMetrics.value;
    const payload: PricingPlanSaveBo = {
      id: f.id,
      planCode: f.planCode,
      kind: 'SUBSCRIBE',
      planName: f.planName,
      priceYuan: Number(f.priceYuan),
      durationWeeks: Number(f.durationWeeks) || 4,
      totalCredits: Number(f.totalCredits),
      weeklyCredits: m.weeklyCredits,
      windowCredits: m.windowCredits,
      windowHours: m.windowHours,
      confirmLowMargin: planNeedsLowMargin.value ? planDialog.confirmLowMargin : false,
      confirmExistingSubscribers: planActiveSubscribers.value > 0 && planTermsChanged.value ? planDialog.confirmExisting : false
    };
    await savePricingPlan(payload);
    ElMessage.success(`套餐「${f.planName}」已保存`);
    planDialog.visible = false;
    await reloadAll();
  } catch (e: any) {
    planDialog.error = e?.msg || e?.message || '保存失败，请稍后再试';
  } finally {
    planDialog.saving = false;
  }
};

const statusBusyId = ref<number | null>(null);
const onTogglePlan = async (p: PricingPlanVo): Promise<void> => {
  const enabling = !isPlanEnabled(p.enabled);
  if (enabling && p.profitLevel === 'RED') {
    ElMessage.warning('保底利润 < 0，不能上架；请先调整整期价或一期积分');
    return;
  }
  try {
    if (enabling && p.profitLevel === 'YELLOW') {
      await ElMessageBox.confirm(`上架后保底利润 ${formatProfitPct(p.floorProfit)}（0–20%），确认上架？`, '上架确认', {
        type: 'warning',
        confirmButtonText: '确认上架',
        cancelButtonText: '取消'
      });
    } else {
      await ElMessageBox.confirm(
        enabling ? `确认上架「${p.planName}」？` : `确认下架「${p.planName}」？下架后租户不可再购买，已订阅不受影响。`,
        enabling ? '上架' : '下架',
        {
          type: 'warning',
          confirmButtonText: enabling ? '上架' : '下架',
          cancelButtonText: '取消'
        }
      );
    }
  } catch {
    return;
  }
  statusBusyId.value = p.id;
  try {
    await changePricingPlanStatus({
      id: p.id,
      enabled: enabling,
      confirmLowMargin: enabling && p.profitLevel === 'YELLOW' ? true : undefined
    });
    ElMessage.success(enabling ? '已上架' : '已下架');
    await reloadAll();
  } catch {
    /* 请求层已提示错误 */
  } finally {
    statusBusyId.value = null;
  }
};

/* ---------------- D03：未保存改动离开确认（复用 dirtyEntries / hasDirtyEdits） ---------------- */
const confirmLeaveIfDirty = (): Promise<boolean> => {
  if (!hasDirtyEdits.value) return Promise.resolve(true);
  return ElMessageBox.confirm('当前有未保存的倍率修改，离开将丢失这些改动。', '有未保存的改动', {
    type: 'warning',
    confirmButtonText: '离开并丢弃',
    cancelButtonText: '继续编辑'
  })
    .then(() => true)
    .catch(() => false);
};
onBeforeRouteLeave(async () => (hasDirtyEdits.value ? await confirmLeaveIfDirty() : true));

const onBeforeUnload = (e: BeforeUnloadEvent): void => {
  if (!hasDirtyEdits.value) return;
  e.preventDefault();
  e.returnValue = '';
};

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload);
  void reloadAll();
});
onUnmounted(() => window.removeEventListener('beforeunload', onBeforeUnload));
</script>

<style scoped>
.pricing-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.pricing-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.pricing-card {
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
}
.pricing-card :deep(.el-card__header) {
  padding: 12px 16px;
  border-bottom: 1px solid var(--app-rule);
}
.pricing-card :deep(.el-card__body) {
  padding: 14px 16px;
}
.pricing-state {
  padding: 8px 0;
}
.pricing-state__btn {
  margin-top: 10px;
}
.pricing-state-card {
  min-height: 180px;
}
.pricing-alert {
  margin-bottom: 8px;
}
/* D18：顶部体检条（无问题不渲染） */
.health-bar {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
}
.health-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 10px;
  min-width: 0;
  font-size: var(--dcs-font-sm);
}
.health-text {
  flex: 1 1 220px;
  min-width: 0;
  color: var(--app-text);
  overflow-wrap: anywhere;
}
/* D01 / Q3：常驻可关提示条 */
.save-banner-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}
.save-banner-head .bar-title {
  min-width: 0;
  overflow-wrap: anywhere;
}
.publish-blocked-actions {
  margin-top: 8px;
}
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.card-head__text {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 8px;
  min-width: 0;
}
.card-title {
  color: var(--app-text);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
}
.card-sub {
  color: var(--app-faint);
  font-size: var(--dcs-font-sm);
}
.search-input {
  width: 230px;
}

/* 顶部设置条 */
.settings-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px 22px;
}
.settings-item {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  min-width: 0;
}
.settings-label {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  white-space: nowrap;
}
.settings-k-input {
  width: 108px;
}
.settings-value {
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.settings-value--text {
  font-size: var(--dcs-font-base);
  font-weight: 500;
}
.settings-sub {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.settings-tip {
  margin: 10px 0 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
}

/* 待生效预约 */
.pending-block {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--app-rule);
}
.pending-title {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  margin-bottom: 6px;
}
.pending-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.pending-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  padding: 6px 10px;
  background: var(--app-raised);
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  font-size: var(--dcs-font-sm);
  color: var(--app-muted);
  min-width: 0;
}
.pending-scope {
  color: var(--app-text);
  font-weight: 500;
  overflow-wrap: anywhere;
}
.pending-val,
.pending-time {
  font-variant-numeric: tabular-nums;
}
.pending-reason {
  flex: 1 1 140px;
  min-width: 0;
  color: var(--app-faint);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 厂商分组 */
.provider-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.provider-group {
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  overflow: hidden;
}
.provider-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding: 9px 12px;
  background: var(--app-raised);
}
.provider-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0;
  background: transparent;
  border: 0;
  cursor: pointer;
  font: inherit;
  color: var(--app-text);
  text-align: left;
}
.provider-arrow {
  display: inline-block;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  transition: transform 0.15s;
}
.provider-arrow.open {
  transform: rotate(90deg);
}
.provider-name {
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
}
.provider-code {
  color: var(--app-faint);
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: var(--dcs-font-xs);
}
.provider-count {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}
.provider-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 6px;
  min-width: 0;
}
.provider-label {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.mult-input {
  width: 128px;
}
.provider-eff {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}
.provider-eff b {
  color: var(--app-text);
}
.provider-body {
  border-top: 1px solid var(--app-rule);
}

/* 模型表（窄屏容器内横滚，页面不横向溢出） */
.model-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
}
.model-cols,
.model-row {
  display: grid;
  grid-template-columns: minmax(180px, 1.4fr) 130px 190px 160px 120px 200px;
  column-gap: 10px;
  align-items: center;
  min-width: 1020px;
}
.model-cols {
  padding: 8px 12px 4px;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  border-bottom: 1px solid var(--app-rule);
}
.model-row {
  padding: 9px 12px;
  border-bottom: 1px solid var(--app-rule);
  font-size: var(--dcs-font-base);
  color: var(--app-muted);
}
.model-row:last-child {
  border-bottom: 0;
}
.model-name {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 6px;
  min-width: 0;
}
.model-title {
  color: var(--app-text);
  font-weight: 500;
  overflow-wrap: anywhere;
}
.model-id {
  color: var(--app-faint);
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.model-flag {
  flex-shrink: 0;
}
.model-cell {
  min-width: 0;
  font-variant-numeric: tabular-nums;
}
.model-ref {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.model-cost-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px 4px;
}
.model-cost {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
}
.model-meta {
  display: block;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
}
.model-mult {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px 4px;
}
.model-eff {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
.model-eff b {
  color: var(--app-text);
}
.model-dash {
  color: var(--app-faint);
}
.model-credit {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.credit-nums {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
}

/* 套餐区 */
.template-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 10px;
  margin-bottom: 14px;
}
.template-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
}
.template-head {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--app-text);
}
.template-code {
  color: var(--app-faint);
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: var(--dcs-font-xs);
}
.template-price {
  color: var(--app-text);
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.template-price span {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  font-weight: 400;
}
.template-credits {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  margin-bottom: 4px;
}
.plan-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(250px, 1fr));
  gap: 12px;
}
.plan-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
}
.plan-card--off {
  background: var(--app-raised);
  color: var(--app-muted);
}
.plan-card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}
.plan-name {
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
}
.plan-code {
  margin-left: 6px;
  color: var(--app-faint);
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: var(--dcs-font-xs);
}
.plan-price-row {
  color: var(--app-text);
  font-size: var(--dcs-font-2xl);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.plan-price-row span {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  font-weight: 400;
}
.plan-facts {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
}
.plan-facts b {
  color: var(--app-text);
}
.plan-profit {
  border-top: 1px solid var(--app-rule);
  padding-top: 6px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.profit-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.profit-row b {
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  font-variant-numeric: tabular-nums;
}
.profit-right {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 4px 6px;
}
.plan-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}

/* 变更记录 */
.log-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
}
.log-cols,
.log-row {
  display: grid;
  grid-template-columns: 90px 140px 190px 210px minmax(140px, 1fr) 140px 90px;
  column-gap: 10px;
  align-items: start;
  min-width: 1020px;
}
.log-cols {
  padding: 0 0 6px;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  border-bottom: 1px solid var(--app-rule);
}
.log-row {
  padding: 8px 0;
  border-bottom: 1px solid var(--app-rule);
  font-size: var(--dcs-font-sm);
  color: var(--app-muted);
}
.log-row:last-child {
  border-bottom: 0;
}
.log-who {
  color: var(--app-text);
}
.log-scope,
.log-change {
  overflow-wrap: anywhere;
}
.log-reason {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 提示条（红条 / 黄条） */
.bar {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: var(--app-card-radius);
  border-left: 3px solid transparent;
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
}
.bar--danger {
  background: var(--dcs-color-danger-light-9);
  color: var(--el-color-danger-dark-2);
  border-left-color: var(--dcs-color-danger);
}
.bar--warn {
  background: var(--dcs-color-warning-light-9);
  color: var(--el-color-warning-dark-2);
  border-left-color: var(--dcs-color-warning);
}
.bar-title {
  font-weight: 600;
}
.bar-list {
  margin: 4px 0 0;
  padding-left: 18px;
}

/* 影响预览弹窗 */
.preview-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.preview-item {
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
}
.preview-change-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 4px 8px;
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
}
.preview-change-val {
  color: var(--app-muted);
}
.preview-section {
  margin-top: 10px;
}
.preview-section-title {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  margin-bottom: 4px;
}
.preview-empty {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  padding: 4px 0;
}
.preview-scroll {
  max-height: 220px;
  overflow: auto;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
}
.pv-cols,
.pv-row {
  display: grid;
  column-gap: 8px;
  align-items: center;
  padding: 5px 8px;
  min-width: 720px;
  font-size: var(--dcs-font-xs);
}
.pv-cols-model {
  grid-template-columns: minmax(180px, 1.2fr) 150px minmax(220px, 1.3fr);
}
.pv-cols-plan {
  grid-template-columns: minmax(140px, 1fr) 170px 170px 100px;
}
.pv-cols-diff {
  grid-template-columns: minmax(180px, 1.2fr) 110px 190px 190px;
}
.pv-cols {
  position: sticky;
  top: 0;
  background: var(--app-raised);
  color: var(--app-faint);
  border-bottom: 1px solid var(--app-rule);
}
.pv-row {
  color: var(--app-muted);
  border-bottom: 1px solid var(--app-rule);
}
.pv-row:last-child {
  border-bottom: 0;
}
.pv-model {
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.pv-nums {
  font-variant-numeric: tabular-nums;
}
.preview-form {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.preview-field {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
}
.preview-field--reason {
  align-items: flex-start;
}
.preview-label {
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  min-width: 120px;
}
.preview-date {
  width: 210px;
}
.reason-input {
  flex: 1 1 240px;
  min-width: 0;
}
.preview-error {
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-xs);
}
.preview-confirm {
  margin-top: 0;
}

/* 改成本价弹窗 */
.cost-ref {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  padding: 8px 10px;
  background: var(--app-raised);
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
}
.cost-ref-val {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-variant-numeric: tabular-nums;
}
.cost-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-top: 12px;
}
/* D02：批量粘贴成本入口 */
.batch-block {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-raised);
}
.batch-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
}
.batch-hint {
  flex: 1 1 200px;
  min-width: 0;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.batch-body {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.batch-textarea :deep(.el-textarea__inner) {
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: var(--dcs-font-sm);
}
.batch-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
}
.batch-cols,
.batch-row {
  display: grid;
  grid-template-columns: 44px 90px minmax(160px, 1.2fr) 70px 70px 70px 70px;
  column-gap: 8px;
  align-items: center;
  padding: 5px 8px;
  min-width: 620px;
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}
.batch-cols {
  background: var(--app-raised);
  color: var(--app-faint);
  border-bottom: 1px solid var(--app-rule);
}
.batch-row {
  color: var(--app-muted);
  border-bottom: 1px solid var(--app-rule);
}
.batch-row:last-child {
  border-bottom: 0;
}
.batch-row--error {
  background: var(--dcs-color-danger-light-9);
  color: var(--el-color-danger-dark-2);
}
.batch-row--error .batch-error {
  grid-column: 2 / -1;
  overflow-wrap: anywhere;
}
.batch-model {
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.batch-note {
  margin: 0;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}
.batch-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 8px;
}
.batch-stats {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.cost-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.cost-field :deep(.el-input-number) {
  width: 100%;
}
.calc-block {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-raised);
}
.calc-title {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  margin-bottom: 8px;
}
.calc-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.calc-list-inputs {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}
.calc-result {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-variant-numeric: tabular-nums;
}
.calc-note {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}

/* 套餐编辑弹窗 */
.plan-warn-red {
  color: var(--dcs-color-danger);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
  margin-bottom: 8px;
}
.plan-form-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.plan-derived {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 8px;
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-raised);
}
.derived-item {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.derived-item b {
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  font-variant-numeric: tabular-nums;
}
.plan-formula {
  margin: 8px 0 0;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}

/* 响应式：992 以下卡头竖排；640 以下弹窗网格单列 */
@media (max-width: 992px) {
  .card-head {
    flex-direction: column;
    align-items: flex-start;
  }
  .search-input {
    width: 100%;
  }
  .provider-head {
    flex-direction: column;
    align-items: flex-start;
  }
}
@media (max-width: 640px) {
  .settings-item {
    width: 100%;
  }
  .cost-grid,
  .calc-grid,
  .plan-form-grid {
    grid-template-columns: 1fr;
  }
  .preview-label {
    min-width: 0;
    width: 100%;
  }
  .preview-date {
    width: 100%;
  }
}
</style>
