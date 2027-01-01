<template>
  <div class="dcs-ops-page">
    <OperationsPageHeader
      title="用量与成本"
      eyebrow="AI 用量与成本"
      subtitle="看清今天和本月用了多少 token、估算花了多少钱；计费未开启时用量照记、不扣费。"
    >
      <template #actions>
        <el-button :icon="Refresh" :loading="overviewLoading" @click="loadAll">刷新数据</el-button>
      </template>
    </OperationsPageHeader>

    <!-- 平台转向 §3.4.5（2026-12-14）：计费模块关着时，这页的金额只是「记下来的用量」、不会真扣——
         页头下面说清楚，免得用户对着成本数字以为在被扣费 -->
    <BillingClosedNotice />

    <!-- 租户上下文：平台管理员选中租户贯穿全部读接口与导出 -->
    <div v-if="viewPerms.canSelectTenant" class="tenant-bar">
      <span class="section-title">查看租户</span>
      <el-select
        v-model="selectedTenantId"
        class="operator-tenant"
        filterable
        clearable
        :loading="tenantLoading"
        placeholder="选择租户（默认当前登录租户）"
        aria-label="选择租户查看成本看板"
        @change="onTenantChange"
      >
        <el-option v-for="t in tenantOptions" :key="String(t.tenantId)" :label="tenantLabel(t)" :value="String(t.tenantId)" />
      </el-select>
      <span class="usage-hint">{{ selectedTenantId ? '总览、按人汇总、明细、分析与导出均跟随所选租户' : '未选租户：按当前登录租户' }}</span>
      <span v-if="tenantFailed" class="usage-hint">租户列表暂时读不到，刷新后再试</span>
    </div>

    <!-- Q4-1 成本看板：默认所有登录用户可见，先看概览再按权限决定是否展示按人汇总 / 管理页签 -->
    <el-card shadow="never" class="usage-overview-card">
      <div v-if="overviewLoading" class="usage-state">正在读取用量概览…</div>
      <div v-else-if="overviewError" class="usage-state">
        <p class="ui-error">用量概览暂时读不到，点右上角「刷新数据」重试。</p>
        <el-button size="small" @click="loadOverview">重试</el-button>
      </div>
      <div v-else class="ui-kpi-strip usage-overview-strip">
        <div class="ui-kpi">
          <span class="ui-kpi__label">今日 tokens</span>
          <strong class="ui-kpi__value">{{ formatTokens(overview?.todayTokens) }}</strong>
          <span class="ui-kpi__hint">今天全部调用合计</span>
        </div>
        <div class="ui-kpi">
          <span class="ui-kpi__label">今日估算成本</span>
          <strong class="ui-kpi__value">{{ formatCost(overview?.todayCostAmount, overview?.todayCostKnown !== false) }}</strong>
          <span class="ui-kpi__hint">缺模型价格时显示 --</span>
        </div>
        <div class="ui-kpi">
          <span class="ui-kpi__label">本月累计成本</span>
          <strong class="ui-kpi__value">{{ formatCost(overview?.monthCostAmount, overview?.monthCostKnown !== false) }}</strong>
          <span class="ui-kpi__hint">本自然月估算合计</span>
        </div>
        <div class="ui-kpi">
          <span class="ui-kpi__label">计费状态</span>
          <strong class="ui-kpi__value">{{ overview?.billingEnabled === true ? '已开启' : '未开启' }}</strong>
          <span class="ui-kpi__hint">{{ overview?.billingEnabled === true ? '按当前计费配置扣费' : '不扣费，用量照记' }}</span>
        </div>
      </div>
      <p v-if="!viewPerms.canViewDetail" class="usage-member-hint">按人汇总与调用明细仅管理员可见</p>
    </el-card>

    <el-card v-if="viewPerms.canViewByOperator" shadow="never" class="operator-card">
      <template #header>
        <div class="filter-row operator-head">
          <span class="section-title">{{ viewPerms.canSelectTenant ? '按人汇总（跟随所选租户）' : '本租户按人汇总' }} · {{ operatorWindowLabel }}</span>
          <span v-if="operatorTotal > 0" class="usage-hint">共 {{ operatorTotal }} 人 · 合计 {{ formatCount(operatorCallsTotal) }} 次调用</span>
          <span v-if="operatorTotal > 0 && operatorReconcileText" class="usage-hint">{{ operatorReconcileText }}</span>
        </div>
      </template>
      <div v-if="operatorLoading" class="usage-state">正在读取按人汇总…</div>
      <div v-else-if="operatorError" class="usage-state">
        <p class="ui-error">按人汇总暂时看不到，稍后点右上角「刷新数据」再试。</p>
        <el-button size="small" @click="loadByOperator">重试</el-button>
      </div>
      <div v-else-if="operatorRows.length === 0" class="ui-empty">
        <p class="ui-empty__title">这段时间没有用量记录</p>
        <p class="ui-empty__hint">有调用发生后，这里会按操作人汇总调用数、tokens 和估算成本。</p>
      </div>
      <div v-else class="usage-table-wrap">
        <el-table :data="operatorRows" class="ui-table operator-table dcs-table-only">
          <el-table-column label="操作人" prop="label" min-width="160" show-overflow-tooltip />
          <el-table-column label="调用数" prop="callsText" width="120" align="right" class-name="ui-num" />
          <el-table-column label="Tokens" prop="tokensText" width="160" align="right" class-name="ui-num" />
          <el-table-column label="估算成本" prop="costText" width="140" align="right" class-name="ui-num" />
        </el-table>
        <div class="dcs-mobile-list operator-mobile-list">
          <div v-for="(row, idx) in operatorRows" :key="row.label + '-' + idx" class="dcs-mobile-card">
            <div class="dcs-card-head">
              <span class="dcs-card-title">{{ row.label }}</span>
            </div>
            <div class="dcs-card-meta operator-mobile-meta">
              <span>调用数 <b>{{ row.callsText }}</b></span>
              <span>Tokens <b>{{ row.tokensText }}</b></span>
              <span>估算成本 <b>{{ row.costText }}</b></span>
            </div>
          </div>
        </div>
      </div>
    </el-card>

    <!-- AI 缺口批 Q5（2026-10-14）：明细 / 用量分析 双页签；仅管理员/平台角色展示与请求 -->
    <el-tabs v-if="viewPerms.canViewDetail" v-model="activeTab" class="usage-tabs" @tab-change="onTabChange">
      <el-tab-pane label="明细" name="detail">
        <div class="mb-4">
          <!-- 各调用方分布 -->
          <el-card v-if="summary && summary.costByCaller" shadow="never" class="caller-overview-card">
            <template #header><span>本租户全部调用（不随下方筛选）</span></template>
            <div class="ui-kpi-strip caller-strip">
              <div v-for="(cost, caller) in summary.costByCaller" :key="caller" class="ui-kpi">
                <span class="ui-kpi__label">{{ callerLabel(String(caller)) }}</span>
                <strong class="ui-kpi__value">{{ formatCost(cost) }}</strong>
                <span class="ui-kpi__hint">{{ summary.byCaller[caller] || 0 }} 次调用</span>
              </div>
            </div>
          </el-card>
          <!-- 汇总失败时整张卡会消失，像这个模块不存在；留一张说明卡，别让版面无声塌掉 -->
          <el-card v-else-if="summaryError" shadow="never" class="caller-overview-card">
            <template #header><span>本租户全部调用（不随下方筛选）</span></template>
            <p class="ui-error">调用方成本暂时取不到，点右上角「刷新数据」重试。</p>
          </el-card>
        </div>

        <el-card shadow="never" class="dcs-ops-table-card">
          <template #header>
            <div class="filter-row">
              <el-select v-model="queryParams.caller" class="usage-caller" clearable placeholder="调用方" @change="handleQuery">
                <el-option v-for="[value, label] in callerOptions" :key="value" :label="label" :value="value" />
              </el-select>
              <!-- 2026-10-30 题15（方案A）：副标题承诺「定位失败请求」，就得有状态与时间两个筛选 -->
              <el-select v-model="queryParams.success" class="usage-status" clearable placeholder="状态" aria-label="按状态筛选" @change="handleQuery">
                <el-option label="成功" value="1" />
                <el-option label="失败" value="0" />
              </el-select>
              <!-- 2026-12-26 Q6-1：筛选一条——主条只留调用方/状态，场景/配置 ID/时间范围收进「更多筛选」 -->
              <span class="more-filter-trigger-wrap">
                <el-popover ref="moreFilterPopoverRef" placement="bottom-start" :width="320" trigger="click">
                  <template #reference>
                    <el-button plain :type="moreFilterCount ? 'primary' : ''">
                      更多筛选<span v-if="moreFilterCount" class="more-filter-badge">{{ moreFilterCount }}</span>
                    </el-button>
                  </template>
                  <div class="more-filter-panel">
                    <div class="more-filter-grid">
                      <el-form-item prop="scene">
                        <!-- 2026-10-31 题6：板上题15 方案 A 承诺过的两个预留筛选，之前只有查询参数、界面上没有入口。
                             场景用下拉（选项取自下面 sceneLabel 的同一套已知段），避免用户照着中文列名去输英文原文却筛不到 -->
                        <el-select
                          v-model="queryParams.scene"
                          class="usage-scene"
                          clearable
                          placeholder="场景"
                          aria-label="按场景筛选"
                          @change="handleQuery"
                        >
                          <el-option v-for="[value, label] in sceneOptions" :key="value" :label="label" :value="value" />
                        </el-select>
                      </el-form-item>
                      <el-form-item prop="configId">
                        <el-input
                          v-model="queryParams.configId"
                          class="usage-config"
                          clearable
                          placeholder="配置 ID"
                          aria-label="按配置 ID 精确筛选"
                          @input="queryParams.configId = String(queryParams.configId ?? '').replace(/\D/g, '')"
                          @keyup.enter="handleQuery"
                          @clear="handleQuery"
                        />
                      </el-form-item>
                      <el-form-item class="more-filter-date">
                        <el-date-picker
                          v-model="timeRange"
                          class="usage-range"
                          type="daterange"
                          value-format="YYYY-MM-DD"
                          range-separator="~"
                          start-placeholder="开始日期"
                          end-placeholder="结束日期"
                          aria-label="按调用时间范围筛选"
                          @change="handleQuery"
                        />
                      </el-form-item>
                    </div>
                    <div class="more-filter-actions">
                      <el-button @click="resetMoreFilters">重置</el-button>
                      <el-button type="primary" @click="applyMoreFilters">搜索</el-button>
                    </div>
                  </div>
                </el-popover>
              </span>
              <el-button type="primary" :icon="Search" @click="handleQuery">搜索</el-button>
              <el-button :icon="RefreshLeft" @click="resetQuery">重置</el-button>
              <!-- AI 缺口批 Q7：按当前筛选导出明细 Excel -->
              <el-button :icon="Download" :loading="exporting" @click="exportUsage">导出 Excel</el-button>
              <TableColumnSettings v-model="hiddenColumns" :columns="detailColumnOptions" storage-key="ai-usage-detail" />
            </div>
          </template>
          <div v-if="listError && !loading" class="usage-state">
            <p class="ui-error">当前筛选下的调用明细暂时读不到，点「重试」再试。</p>
            <el-button size="small" @click="loadList">重试</el-button>
          </div>
          <template v-else>
          <div class="usage-table-wrap">
            <el-table v-loading="loading" :data="usageList" class="ui-table dcs-table-only usage-detail-table" :row-class-name="rowClassName">
              <el-table-column v-if="isDetailColVisible('createTime')" label="时间" prop="createTime" width="168" />
              <el-table-column v-if="isDetailColVisible('caller')" label="调用方" width="118">
                <template #default="{ row }">
                  <span class="ui-pill ui-pill--muted">{{ callerLabel(row.caller) }}</span>
                </template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('scene')" width="116" show-overflow-tooltip>
                <template #header>
                  场景
                  <el-tooltip placement="top" content="这次调用在业务里的位置：第几轮会话、标题生成、追问建议等">
                    <span class="col-info">ⓘ</span>
                  </el-tooltip>
                </template>
                <template #default="{ row }">{{ sceneLabel(row.scene) }}</template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('modelName')" label="模型" prop="modelName" min-width="120" show-overflow-tooltip />
              <!-- 2026-10-31 题1：配置 ID 在界面上一直没有出处，筛选框成了「得先知道值才能用」的死入口。
                   这里只显示尾 6 位（19 位整串会把列撑破），悬停看全串，点一下复制，直接粘到上方筛选框 -->
              <el-table-column v-if="isDetailColVisible('configId')" width="118" align="center">
                <template #header>
                  配置
                  <el-tooltip placement="top" content="这条调用用的是哪一条模型配置；点尾号复制完整 ID，粘到上方「配置 ID」筛选框即可">
                    <span class="col-info">ⓘ</span>
                  </el-tooltip>
                </template>
                <template #default="{ row }">
                  <el-tooltip v-if="row.configId" placement="top" :content="String(row.configId)">
                    <span class="cfg-id" @click="copyConfigId(row.configId)">…{{ configTail(row.configId) }}</span>
                  </el-tooltip>
                  <span v-else class="muted">--</span>
                </template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('billingMode')" label="计费模式" width="110" align="center">
                <template #default="{ row }">
                  <span class="ui-pill ui-pill--muted">{{ billingModeLabel(row.billingMode) }}</span>
                </template>
              </el-table-column>
              <!-- 2026-10-31 题5 案1：Token 拆三列（输入/输出/缓存）——费用翻倍时一眼看出是
                   输入变大还是缓存没命中；缓存为 0 显示 --（无信息量不占视线） -->
              <el-table-column v-if="isDetailColVisible('promptTokens')" width="96" align="right" class-name="ui-num">
                <template #header>
                  输入
                  <el-tooltip placement="top" content="发送给模型的全部 Token（系统提示词 + 历史 + 本轮输入）">
                    <span class="col-info">ⓘ</span>
                  </el-tooltip>
                </template>
                <template #default="{ row }">{{ fmtNum(row.promptTokens) }}</template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('completionTokens')" width="96" align="right" class-name="ui-num">
                <template #header>
                  输出
                  <el-tooltip placement="top" content="模型生成的 Token（回答 + 工具调用参数）">
                    <span class="col-info">ⓘ</span>
                  </el-tooltip>
                </template>
                <template #default="{ row }">{{ fmtNum(row.completionTokens) }}</template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('cachedPromptTokens')" width="96" align="right" class-name="ui-num">
                <template #header>
                  缓存
                  <el-tooltip placement="top" content="命中缓存的输入部分（更便宜）；0 表示这次没命中缓存">
                    <span class="col-info">ⓘ</span>
                  </el-tooltip>
                </template>
                <template #default="{ row }">
                  <span :class="{ muted: !row.cachedPromptTokens }">{{ row.cachedPromptTokens ? fmtNum(row.cachedPromptTokens) : '--' }}</span>
                </template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('latencyMs')" label="耗时(ms)" prop="latencyMs" width="78" align="right" class-name="ui-num" />
              <el-table-column v-if="isDetailColVisible('baseCost')" label="基础成本" width="105" align="right" class-name="ui-num">
                <template #default="{ row }">{{ money(row.baseCostAmount ?? row.unitPrice, row.currency, row.costKnown) }}</template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('serviceFee')" label="服务费" width="105" align="right" class-name="ui-num">
                <template #default="{ row }">
                  <span>{{ money(row.serviceFeeAmount, row.currency) }}</span>
                  <span v-if="row.serviceFeeRate" class="fee-rate">({{ Number(row.serviceFeeRate).toFixed(2) }}%)</span>
                </template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('costAmount')" label="最终消耗" width="100" align="right" class-name="ui-num">
                <template #default="{ row }">
                  <span :class="{ 'cost-zero': row.costAmount != null && Number(row.costAmount) === 0 }">{{ money(row.costAmount, row.currency, row.costKnown) }}</span>
                </template>
              </el-table-column>
              <el-table-column v-if="isDetailColVisible('status')" label="状态" width="78" align="center">
                <template #default="{ row }">
                  <span class="status-text" :class="`status-text--${usageStatusMeta(row.success).tone}`">
                    <span class="status-dot" aria-hidden="true" />{{ usageStatusMeta(row.success).label }}
                  </span>
                </template>
              </el-table-column>
              <!-- 业务反馈批1015c Q9(拍板A)：错误列不再裸出库内英文原文（管理员满屏英文吓人）——
                   全站公共映射 humanizeAiError 归类成中文短语（与聊天错误卡同表），Q4.23 再补模型流式异常；
                   悬停 title 同样走中文映射（不把库内英文原文露给用户），单行只调一次映射；
                   nowrap+ellipsis 防长原文换行撑高行 -->
              <el-table-column v-if="isDetailColVisible('errorMsg')" label="错误" prop="errorMsg" min-width="132">
                <template #default="{ row }">
                  <span v-if="row.errorMsg" :title="usageErrorTitle(row.errorMsg)" class="error-ellipsis">
                    {{ usageErrorTitle(row.errorMsg) }}
                  </span>
                  <template v-else>--</template>
                </template>
              </el-table-column>
              <template #empty>
                <div class="ui-empty">
                  <p class="ui-empty__title">当前筛选下没有调用明细</p>
                  <p class="ui-empty__hint">换个调用方或重置筛选后再看；有调用发生后这里会逐条列出 Token 与成本</p>
                </div>
              </template>
            </el-table>
          </div>
          <!-- U-09：≤992 调用明细表改卡片（手机上不再整表横滑；列宽预算改了要同步这里与 .usage-table-wrap 的说明） -->
          <div class="dcs-mobile-list">
            <div v-if="loading && !usageList.length" class="ui-empty">
              <p class="ui-empty__title">正在读取调用明细…</p>
            </div>
            <template v-else>
              <div v-if="usageList.length === 0" class="ui-empty">
                <p class="ui-empty__title">当前筛选下没有调用明细</p>
                <p class="ui-empty__hint">换个调用方或重置筛选后再看；有调用发生后这里会逐条列出 Token 与成本</p>
              </div>
              <div v-for="row in usageList" :key="row.usageId" class="dcs-mobile-card" :class="{ 'usage-card--fail': row.success !== '1' }">
                <div class="dcs-card-head">
                  <span class="dcs-card-title">{{ sceneLabel(row.scene) }}</span>
                  <span class="dcs-card-badge">
                    <span class="status-text" :class="`status-text--${usageStatusMeta(row.success).tone}`">
                      <span class="status-dot" aria-hidden="true" />{{ usageStatusMeta(row.success).label }}
                    </span>
                  </span>
                </div>
                <div class="dcs-card-meta">
                  <span class="ui-pill ui-pill--muted">{{ callerLabel(row.caller) }}</span>
                  <span>{{ row.modelName || '--' }}</span>
                  <span>{{ billingModeLabel(row.billingMode) }}</span>
                </div>
                <div class="dcs-card-meta">
                  <span>Token {{ tokenText(row) }}</span>
                  <span>{{ row.latencyMs }}ms</span>
                  <span :class="{ 'cost-zero': row.costAmount != null && Number(row.costAmount) === 0 }">消耗 {{ money(row.costAmount, row.currency, row.costKnown) }}</span>
                </div>
                <!-- 2026-11-01：桌面有「配置」列，卡片也得看得见尾号并能复制，否则手机上方的配置 ID 筛选框只能靠先知值 -->
                <div v-if="row.configId" class="dcs-card-meta">
                  <span>配置 <span class="cfg-id" @click="copyConfigId(row.configId)">…{{ configTail(row.configId) }}</span></span>
                </div>
                <div v-if="row.errorMsg" class="dcs-card-foot">
                  <span class="dcs-card-time" :title="usageErrorTitle(row.errorMsg)">错误：{{ usageErrorTitle(row.errorMsg) }}</span>
                </div>
                <div class="dcs-card-foot">
                  <span class="dcs-card-time">{{ row.createTime }}</span>
                </div>
              </div>
            </template>
          </div>
          </template>
          <pagination
            v-show="total > 0"
            :total="total"
            v-model:page="queryParams.pageNum"
            v-model:limit="queryParams.pageSize"
            @pagination="loadList"
          />
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="用量分析" name="analysis" lazy>
        <el-card shadow="never" class="analysis-card">
          <template #header>
            <div class="filter-row analysis-filter">
              <el-date-picker
                v-model="analysisRange"
                type="daterange"
                value-format="YYYY-MM-DD"
                range-separator="~"
                start-placeholder="开始日期"
                end-placeholder="结束日期"
                style="width: 260px"
                :clearable="false"
              />
              <el-button type="primary" :icon="Search" @click="loadAnalysis">搜索</el-button>
              <el-button :icon="Download" :loading="exporting" @click="exportAnalysis">导出分析报表</el-button>
              <div v-if="analysis?.summary" class="analysis-summary">
                <span
                  >窗口内 <b>{{ fmtNum(analysis.summary.calls) }}</b> 次调用</span
                >
                <span
                  >成功率 <b>{{ Number(analysis.summary.successRate || 0).toFixed(1) }}%</b></span
                >
                <span
                  >平均耗时 <b>{{ fmtNum(analysis.summary.avgLatencyMs) }}</b> ms</span
                >
                <span
                  >消耗 <b>{{ money(analysis.summary.totalCost, analysis.summary.currency, analysis.summary.costKnown) }}</b></span
                >
              </div>
            </div>
          </template>
          <div v-if="analysisError && !analysisLoading" class="usage-state">
            <p class="ui-error">用量分析暂时读不到，点「重试」再试。</p>
            <el-button size="small" @click="loadAnalysis">重试</el-button>
          </div>
          <div v-else-if="analysisLoading" class="usage-state">正在读取用量分析…</div>
          <div v-else-if="analysis && analysis.summary && Number(analysis.summary.calls) === 0" class="usage-state">
            所选时间窗口内没有调用记录。
          </div>
          <div v-else-if="analysisMeta.hideAmountCharts" class="usage-state">价格信息不完整，暂时无法显示金额图。</div>
          <el-row v-show="!analysisError && !analysisMeta.hideAmountCharts" :gutter="14">
            <el-col :span="24">
              <div class="chart-title">{{ analysisMeta.trendTitle }}</div>
              <div ref="trendRef" class="chart chart-lg" />
            </el-col>
            <el-col :xs="24" :sm="12">
              <div class="chart-title">{{ analysisMeta.modelTitle }}</div>
              <div ref="modelRef" class="chart" />
            </el-col>
            <el-col :xs="24" :sm="12">
              <div class="chart-title">{{ analysisMeta.userTitle }}</div>
              <div ref="userRef" class="chart" />
            </el-col>
            <el-col :span="24">
              <div class="chart-title">{{ analysisMeta.deptTitle }}</div>
              <div ref="deptRef" class="chart" />
            </el-col>
          </el-row>
        </el-card>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
import { ElMessage } from 'element-plus';
import * as echarts from 'echarts';
import { Search, Refresh, RefreshLeft, Download } from '@element-plus/icons-vue';
import { useChartTokens } from '@/utils/chart-theme';
import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue';
import TableColumnSettings from '@/components/TableColumnSettings/index.vue';
import { readHiddenColumns, TABLE_COLUMN_STORAGE_PREFIX, type TableColumnOption } from '@/components/TableColumnSettings/table-columns';
import {
  listAiUsage,
  getAiUsageSummary,
  getAiUsageAnalysis,
  getAiUsageOverview,
  getAiUsageByOperator
} from '@/api/smartdock/ai';
import type { AiUsageVO, AiUsageOverviewVO, AiUsageByOperatorRow, AiUsageAnalysisVO } from '@/api/smartdock/ai/types';
import { listTenant } from '@/api/system/tenant';
import type { TenantVO } from '@/api/system/tenant/types';
import { tenantLabel } from '@/utils/tenantLabel';
import { readSelectedTenantMirror } from '@/utils/scopeContext';
import { useUserStore } from '@/store/modules/user';
import {
  analysisAmountRows,
  analysisChartMeta,
  formatCost,
  formatCount,
  formatTokens,
  initialUsageTenantId,
  resolveOperatorCallsTotal,
  resolveOperatorWindowLabel,
  toOperatorViewRows,
  trendChartPoints,
  usageReconcileText,
  usageTenantParams,
  usageViewPermissions,
  type OperatorSummaryViewRow
} from './usage';
import {
  USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS,
  isUsageDetailColumnVisible,
  usageStatusMeta
} from './usagePolicy';
import { countUsageMoreFilters } from './filterBar';
import { sceneLabel, usageErrorTitle } from './usageLabels';

defineOptions({ name: 'AiUsage' });

const userStore = useUserStore();
const viewPerms = computed(() => usageViewPermissions(userStore.permissions));

const loading = ref(false);
const usageList = ref<AiUsageVO[]>([]);
const total = ref(0);
const summary = ref<any>(null);
/** 汇总取不到时调用方成本卡改说人话，不能留一张无声消失的空卡 */
const summaryError = ref(false);
/** 明细加载失败时给出可重试的人话状态，不拿旧列表冒充成功 */
const listError = ref(false);

/** Q4-1 成本看板：所有人先看 overview；按人汇总与明细按角色按需请求 */
const overview = ref<AiUsageOverviewVO | null>(null);
const overviewLoading = ref(false);
const overviewError = ref(false);
const operatorRows = ref<OperatorSummaryViewRow[]>([]);
const operatorTotal = ref(0);
const operatorCallsTotal = ref(0);
const operatorWindowLabel = ref('近 30 天');
const operatorLoading = ref(false);
const operatorError = ref(false);
const tenantOptions = ref<TenantVO[]>([]);
const tenantLoading = ref(false);
const tenantFailed = ref(false);
const selectedTenantId = ref(initialUsageTenantId(userStore.tenantId, readSelectedTenantMirror(userStore.userId)));
/** Q22-1：只有平台管理员选中租户时才把 tenantId 带给后端；非平台管理员强制本租户 */
const tenantParams = computed(() => usageTenantParams(userStore.permissions, selectedTenantId.value));
let overviewSeq = 0;
let operatorSeq = 0;
let listSeq = 0;
let summarySeq = 0;
let analysisSeq = 0;

const onTenantChange = () => {
  queryParams.pageNum = 1;
  loadOverview();
  if (viewPerms.value.canViewByOperator) loadByOperator();
  if (viewPerms.value.canViewDetail) {
    loadData();
    if (chartsInited) void loadAnalysis();
  }
};

/** 全局切换单位（壳层派发 tenant-changed）后：把「查看租户」同步到当前生效单位并重载 */
const syncTenantFromGlobal = () => {
  const nextTenantId = initialUsageTenantId(userStore.tenantId, readSelectedTenantMirror(userStore.userId));
  if (nextTenantId === selectedTenantId.value) return;
  selectedTenantId.value = nextTenantId;
  onTenantChange();
};

const loadOverview = async () => {
  const seq = ++overviewSeq;
  overviewLoading.value = true;
  overviewError.value = false;
  try {
    const res: any = await getAiUsageOverview(tenantParams.value);
    if (seq !== overviewSeq) return;
    const data = res?.data ?? null;
    overview.value = data;
    overviewError.value = !data;
  } catch {
    if (seq !== overviewSeq) return;
    overview.value = null;
    overviewError.value = true;
  } finally {
    if (seq === overviewSeq) overviewLoading.value = false;
  }
};

const loadTenants = async () => {
  tenantLoading.value = true;
  try {
    const res: any = await listTenant({
      pageNum: 1,
      pageSize: 200,
      tenantId: '',
      contactUserName: '',
      contactPhone: '',
      companyName: ''
    });
    tenantOptions.value = (res?.rows ?? res?.data ?? []) as TenantVO[];
    tenantFailed.value = false;
  } catch {
    tenantOptions.value = [];
    tenantFailed.value = true;
  } finally {
    tenantLoading.value = false;
  }
};

const loadByOperator = async () => {
  if (!viewPerms.value.canViewByOperator) return;
  const seq = ++operatorSeq;
  operatorLoading.value = true;
  operatorError.value = false;
  try {
    const res: any = await getAiUsageByOperator({ ...tenantParams.value });
    if (seq !== operatorSeq) return;
    const payload = res?.data ?? res;
    const rows = (payload?.rows ?? []) as AiUsageByOperatorRow[];
    operatorRows.value = toOperatorViewRows(rows);
    operatorTotal.value = Number.isFinite(Number(payload?.total)) ? Number(payload.total) : operatorRows.value.length;
    operatorWindowLabel.value = resolveOperatorWindowLabel(payload);
    operatorCallsTotal.value = resolveOperatorCallsTotal(payload, rows);
  } catch {
    if (seq !== operatorSeq) return;
    operatorRows.value = [];
    operatorTotal.value = 0;
    operatorCallsTotal.value = 0;
    operatorWindowLabel.value = '近 30 天';
    operatorError.value = true;
  } finally {
    if (seq === operatorSeq) operatorLoading.value = false;
  }
};

const loadAll = () => {
  loadOverview();
  if (viewPerms.value.canSelectTenant && tenantOptions.value.length === 0) loadTenants();
  if (viewPerms.value.canViewByOperator) loadByOperator();
  if (viewPerms.value.canViewDetail) {
    loadData();
    if (chartsInited) void loadAnalysis();
  }
};
const queryParams = reactive({
  pageNum: 1,
  pageSize: 20,
  caller: '',
  scene: '',
  configId: undefined as number | string | undefined,
  // 2026-10-30 题15：'' 表示不过滤（空串走不了「成功/失败」）
  success: ''
});
/** 日期控件值；提交时补成全天的起止时刻，避免只查到 00:00:00 那一秒 */
const timeRange = ref<[string, string] | []>([]);
const moreFilterPopoverRef = ref();
/** 已收起的生效条件数量：场景 / 配置 ID / 时间范围（主条已有调用方+状态） */
const moreFilterCount = computed(() =>
  countUsageMoreFilters({
    scene: queryParams.scene,
    configId: queryParams.configId,
    timeRange: timeRange.value
  })
);
/** Q5.7：明细是否被筛选——有筛选时对账文案只说当前筛选口径，不跟近 30 天按人汇总硬对 */
const detailFiltered = computed(
  () =>
    !!(
      queryParams.caller ||
      queryParams.scene ||
      queryParams.configId ||
      queryParams.success ||
      (timeRange.value && timeRange.value.length > 0)
    )
);
/** Q5.7：按人汇总（近 30 天）与调用明细合计对齐展示（如 474 / 476 说明差 2 次） */
const operatorReconcileText = computed(() => {
  if (!viewPerms.value.canViewDetail || listError.value || loading.value) return '';
  return usageReconcileText(operatorCallsTotal.value, total.value, detailFiltered.value);
});

// 明细列显隐：低价值列首次进入默认收起（本地无设置时用默认隐藏列表），列设置里可随时开回
const DETAIL_COLUMN_STORAGE_KEY = 'ai-usage-detail';
const detailColumnOptions: TableColumnOption[] = [
  { key: 'createTime', label: '时间' },
  { key: 'caller', label: '调用方' },
  { key: 'scene', label: '场景' },
  { key: 'modelName', label: '模型' },
  { key: 'configId', label: '配置' },
  { key: 'billingMode', label: '计费模式' },
  { key: 'promptTokens', label: '输入' },
  { key: 'completionTokens', label: '输出' },
  { key: 'cachedPromptTokens', label: '缓存' },
  { key: 'latencyMs', label: '耗时(ms)' },
  { key: 'baseCost', label: '基础成本' },
  { key: 'serviceFee', label: '服务费' },
  { key: 'costAmount', label: '最终消耗' },
  { key: 'status', label: '状态' },
  { key: 'errorMsg', label: '错误' }
];
const readInitialHiddenColumns = (): string[] => {
  try {
    if (typeof localStorage !== 'undefined' && localStorage.getItem(`${TABLE_COLUMN_STORAGE_PREFIX}${DETAIL_COLUMN_STORAGE_KEY}`) != null) {
      return readHiddenColumns(DETAIL_COLUMN_STORAGE_KEY);
    }
  } catch {
    // 存储不可用时退回默认收列
  }
  return [...USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS];
};
const hiddenColumns = ref<string[]>(readInitialHiddenColumns());
const isDetailColVisible = (key: string) => isUsageDetailColumnVisible(key, hiddenColumns.value);
const buildQuery = () => {
  const [begin, end] = timeRange.value || [];
  // 2026-10-31 题6：配置 ID 是输入框，清空后是空串；后端 BO 的 configId 是 Long，空串/非数字都会绑定失败。
  // 输入框只放行数字（见模板 @input），这里再把空串归一成 undefined，避免把「没填」当条件发出去。
  const rawConfig = queryParams.configId;
  const configId = rawConfig === '' || rawConfig === null ? undefined : rawConfig;
  return {
    ...queryParams,
    ...tenantParams.value,
    configId,
    beginTime: begin ? `${begin} 00:00:00` : undefined,
    endTime: end ? `${end} 23:59:59` : undefined
  };
};
/** 失败行整行浅红底：淡底不是大红，扫读时先看见再决定点开 */
const rowClassName = ({ row }: { row: AiUsageVO }) => (row.success === '1' ? '' : 'usage-row--fail');

/** 业务批3-②(#14)：调用方中文名全集（库内 7 值 + 预留 3 值）——表格、分布卡、筛选下拉共用一源 */
const CALLER_LABELS: Record<string, string> = {
  ASSISTANT_CHAT: '助手会话',
  PROFILE_DIAGNOSE: '画像诊断',
  PROFILE_EMBEDDING: '画像向量化',
  FIELD_GENERATE: '字段生成',
  SCORE_ENHANCE: '评分增强',
  SCORE_RULE_RECOMMEND: '评分规则推荐',
  TEST_CONNECTION: '连接测试',
  SPEED_PROBE: '测速',
  PRICE_DETECT: '价格探测',
  AI_CALL: '通用调用'
};
const callerOptions = Object.entries(CALLER_LABELS);

const callerLabel = (caller: string) => {
  return CALLER_LABELS[caller] || (caller ? `未知(${caller})` : '--');
};

const billingModeLabel = (mode?: string) => {
  const map: Record<string, string> = {
    OFFICIAL_TOKEN: '官方Token',
    FIXED_PER_CALL: '固定单价',
    // 业务批4 Q4-A：第三收法——官方 token 价＋每次固定服务费（回修 dspro P2-7 补标签防英文枚举
    // 直出；m3 P1-3：与配置页下拉统一「官方价＋每次服务费」全角＋）。注：固定单价此处不带
    // 「回退」后缀与配置页有意差异（配置页强调模式语义，流水表按历史事实简写）
    OFFICIAL_PLUS_FEE: '官方价＋每次服务费'
  };
  return map[mode || ''] || mode || '--';
};

/** Q4-1：金额显示一律严格——null / undefined / NaN / costKnown=false 显示 --，不拿 ¥0.00 掩盖 */
const money = (value?: number | null, currency?: string, known?: boolean) => formatCost(value, known !== false, currency);

/** 业务批5 Q6-A：Token 中文化+千分位——治 "in 1000000 / cached 0 / out 189" 英文缩写裸奔
 *  （业务反馈看不懂）；缓存为 0 时隐藏缓存项（无信息量不占宽），非 0 才显示（缓存命中更便宜） */
const fmtNum = (n?: number): string => Number(n || 0).toLocaleString('en-US');

const tokenText = (row: AiUsageVO) => {
  const prompt = row.promptTokens ?? 0;
  const cached = row.cachedPromptTokens ?? 0;
  const completion = row.completionTokens ?? 0;
  const total = row.totalTokens ?? prompt + completion;
  const parts = [`输入 ${fmtNum(prompt)}`];
  if (cached > 0) parts.push(`缓存 ${fmtNum(cached)}`);
  parts.push(`输出 ${fmtNum(completion)}`, `合计 ${fmtNum(total)}`);
  return parts.join(' · ');
};

/** 业务批5 Q6-A：场景列人话映射——库内存的是内部调试串（assist:chat:seq1|sidecar:title），
 *  裸出完全读不懂；分段翻译，未识别的段保留原文（不瞎翻译），null 显示 --。
 *  2026-12-29 Q4.23：场景映射抽到 ./usageLabels（带 :th 后缀的会话串也识别）。 */

/** 配置 ID 只露尾 6 位：19 位整串会把列撑破；完整值走悬停与点击复制 */
const configTail = (id?: string | number | null) => String(id ?? '').slice(-6);

/** 点尾号把完整配置 ID 复制走，粘到上方「配置 ID」筛选框就能按这条配置筛。
 *  2026-11-01：局域网 http 打开时 navigator.clipboard 不存在（非安全上下文），原先只能弹一条「复制没成功」；
 *  补一条 textarea + execCommand 的旧式兜底，再不行才提示手动选中。 */
const copyConfigId = async (id?: string | number | null) => {
  const text = String(id ?? '');
  if (!text) return;
  if (await writeClipboard(text)) {
    ElMessage.success(`已复制配置 ID ${text}`);
    return;
  }
  ElMessage.warning(`复制没成功，配置 ID 是 ${text}`);
};

const writeClipboard = async (text: string): Promise<boolean> => {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch {
    // 落到旧式兜底
  }
  let ta: HTMLTextAreaElement | null = null;
  try {
    ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', '');
    ta.style.position = 'fixed';
    ta.style.top = '-1000px';
    document.body.appendChild(ta);
    ta.select();
    ta.setSelectionRange(0, text.length);
    return document.execCommand('copy');
  } catch {
    return false;
  } finally {
    // select/execCommand 个别浏览器会抛异常，节点放 finally 里摘，避免失败一次就在 body 里留一个隐藏框
    ta?.remove();
  }
};

/** 题6 场景下拉的选项：与 sceneLabel 认得的段一一对应（值仍是库内原文片段，后端按包含匹配）。
 *  不列「会话调用」——侧车串里也带 assist:chat，选了会把标题生成/追问建议一起捞出来，标签名不副实；
 *  以后加新场景段时两边一起改。 */
const sceneOptions: Array<[string, string]> = [
  ['sidecar:title', '标题生成'],
  ['sidecar:followup', '追问建议'],
  ['est', '费用预估'],
];

const loadList = async () => {
  const seq = ++listSeq;
  loading.value = true;
  listError.value = false;
  try {
    const res: any = await listAiUsage(buildQuery() as any);
    if (seq !== listSeq) return;
    usageList.value = res.rows || res.data || [];
    total.value = res.total || 0;
  } catch {
    if (seq !== listSeq) return;
    usageList.value = [];
    total.value = 0;
    listError.value = true;
  } finally {
    if (seq === listSeq) loading.value = false;
  }
};

const loadSummary = async () => {
  const seq = ++summarySeq;
  try {
    const res: any = await getAiUsageSummary(tenantParams.value);
    if (seq !== summarySeq) return;
    summary.value = res.data || null;
    summaryError.value = false;
  } catch {
    if (seq !== summarySeq) return;
    summary.value = null;
    summaryError.value = true;
  }
};

const handleQuery = () => {
  queryParams.pageNum = 1;
  loadList();
};

const resetQuery = () => {
  queryParams.caller = '';
  queryParams.scene = '';
  queryParams.configId = undefined;
  queryParams.success = '';
  timeRange.value = [];
  queryParams.pageNum = 1;
  loadList();
};

/** 更多筛选弹层：查询复用主条 handleQuery 并收起弹层 */
const applyMoreFilters = () => {
  handleQuery();
  moreFilterPopoverRef.value?.hide?.();
};

/** 更多筛选弹层：重置清空全部条件并回到第一页 */
const resetMoreFilters = () => {
  resetQuery();
  moreFilterPopoverRef.value?.hide?.();
};

const loadData = () => {
  loadList();
  loadSummary();
};

// ============ AI 缺口批 Q5/Q6/Q7（2026-10-14）：用量分析页签 + 导出 ============
const { proxy } = getCurrentInstance() as any;
const exporting = ref(false);
const activeTab = ref<'detail' | 'analysis'>('detail');

const defaultRange = (): [string, string] => {
  const end = new Date();
  const begin = new Date(end.getTime() - 29 * 24 * 3600 * 1000);
  const f = (d: Date) => d.toISOString().substring(0, 10);
  return [f(begin), f(end)];
};
const analysisRange = ref<[string, string]>(defaultRange());
const analysis = ref<AiUsageAnalysisVO | null>(null);
const analysisLoading = ref(false);
const analysisError = ref(false);
/** Q7-1（D07）：缺价时标题写已知消耗与缺价次数，纯未知组不画成 0 元 */
const analysisMeta = computed(() => analysisChartMeta(analysis.value?.summary));
/** 图表色随主题切换（A 墨青 / D 青柠） */
const ct = useChartTokens();

const trendRef = ref<HTMLDivElement>();
const modelRef = ref<HTMLDivElement>();
const userRef = ref<HTMLDivElement>();
const deptRef = ref<HTMLDivElement>();
let chartsInited = false;
let trendChart: echarts.ECharts | null = null;
let modelChart: echarts.ECharts | null = null;
let userChart: echarts.ECharts | null = null;
let deptChart: echarts.ECharts | null = null;

/** 惰性页签：首次切入再初始化 echarts（隐藏态初始化拿到 0 尺寸画布） */
const onTabChange = (name: string | number) => {
  if (name === 'analysis') {
    nextTick(() => {
      initCharts();
      void loadAnalysis();
    });
  }
};

const initCharts = () => {
  if (chartsInited) return;
  trendChart = echarts.init(trendRef.value!);
  modelChart = echarts.init(modelRef.value!);
  userChart = echarts.init(userRef.value!);
  deptChart = echarts.init(deptRef.value!);
  window.addEventListener('resize', resizeCharts);
  chartsInited = true;
};

const resizeCharts = () => {
  trendChart?.resize();
  modelChart?.resize();
  userChart?.resize();
  deptChart?.resize();
};

const loadAnalysis = async () => {
  const seq = ++analysisSeq;
  analysisLoading.value = true;
  analysisError.value = false;
  try {
    const [beginDate, endDate] = analysisRange.value || [];
    const res = await getAiUsageAnalysis({ beginDate, endDate, ...tenantParams.value });
    if (seq !== analysisSeq) return;
    analysis.value = res?.data ?? null;
    analysisError.value = !analysis.value;
  } catch {
    if (seq !== analysisSeq) return;
    analysis.value = null;
    analysisError.value = true;
  } finally {
    if (seq === analysisSeq) analysisLoading.value = false;
  }
  if (seq === analysisSeq) renderCharts();
  if (seq === analysisSeq) nextTick(() => resizeCharts());
};

const renderCharts = () => {
  const data = analysis.value;
  if (!data || !chartsInited) return;
  if (analysisMeta.value.hideAmountCharts) return;
  // 趋势：金额柱 + 次数线双轴；纯未知日期柱值为 null，不画成 0 元
  const trend = trendChartPoints(data.trend || []);
  trendChart?.setOption({
    grid: { left: 60, right: 50, top: 30, bottom: 40 },
    tooltip: {
      trigger: 'axis',
      formatter: (items: any) => {
        const idx = Array.isArray(items) ? items[0]?.dataIndex : items?.dataIndex;
        const pt = trend[idx];
        if (!pt) return '';
        const amountText =
          pt.cost === null
            ? `价格未知（${pt.unknownCount} 次）`
            : `已知消耗 ¥${Number(pt.cost).toFixed(4)}${pt.unknownCount > 0 ? ` · 另有 ${pt.unknownCount} 次价格未知` : ''}`;
        return `${pt.day}<br/>${amountText} · ${pt.calls} 次`;
      }
    },
    xAxis: {
      type: 'category',
      data: trend.map((d: any) => d.day?.substring(5)),
      axisLabel: { color: ct.value.faint },
      axisLine: { lineStyle: { color: ct.value.border } }
    },
    yAxis: [
      {
        type: 'value',
        name: '元',
        nameTextStyle: { color: ct.value.faint },
        axisLabel: { color: ct.value.faint, formatter: (v: number) => (v >= 1 ? v : v.toFixed(2)) },
        splitLine: { lineStyle: { color: ct.value.rule } }
      },
      { type: 'value', name: '次', splitLine: { show: false }, nameTextStyle: { color: ct.value.faint }, axisLabel: { color: ct.value.faint } }
    ],
    series: [
      { name: '已知消耗(元)', type: 'bar', data: trend.map((d: any) => d.cost), itemStyle: { color: ct.value.accent }, barMaxWidth: 26 },
      {
        name: '调用次数',
        type: 'line',
        yAxisIndex: 1,
        data: trend.map((d: any) => d.calls),
        itemStyle: { color: ct.value.series[1] },
        lineStyle: { color: ct.value.series[1] },
        smooth: true
      }
    ]
  });
  // 模型占比环图（只含已知金额；无已知数据给空态文案）
  const models = analysisAmountRows(data.modelShare || []).map((m: any) => ({
    name: m.model_name || m.modelName || '(未知模型)',
    value: Number(m.cost || 0)
  }));
  modelChart?.setOption({
    color: ct.value.ramp,
    tooltip: { trigger: 'item', formatter: '{b}<br/>已知消耗 ¥{c}（{d}%）' },
    legend: { type: 'scroll', orient: 'vertical', right: 0, top: 'middle', textStyle: { fontSize: 11, color: ct.value.muted } },
    series: [
      {
        type: 'pie',
        radius: ['38%', '68%'],
        center: ['38%', '50%'],
        avoidLabelOverlap: true,
        itemStyle: { borderColor: ct.value.surface, borderWidth: 2 },
        label: { show: false },
        stillShowZeroSum: false,
        data: models
      }
    ]
  });
  // Top10 用户横向条（含部门；只含已知金额）
  const users = analysisAmountRows(data.topUsers || []).reverse();
  userChart?.setOption({
    grid: { left: 10, right: 70, top: 10, bottom: 20, containLabel: true },
    tooltip: {
      trigger: 'item',
      formatter: (p: any) => {
        const u = users[p.dataIndex];
        if (!u) return '';
        const unknownText = Number(u.unknownCount) > 0 ? ` · 另有 ${u.unknownCount} 次价格未知` : '';
        return `${u.user_name}（${u.dept_name}）<br/>已知消耗 ¥${Number(p.value || 0).toFixed(4)} · ${u.calls} 次${unknownText}`;
      }
    },
    xAxis: { type: 'value', axisLabel: { formatter: (v: number) => v.toFixed(2), color: ct.value.faint }, splitLine: { lineStyle: { color: ct.value.rule } } },
    yAxis: { type: 'category', data: users.map((u: any) => u.user_name), axisLabel: { width: 90, overflow: 'truncate', color: ct.value.muted } },
    series: [{ type: 'bar', data: users.map((u: any) => Number(u.cost || 0)), itemStyle: { color: ct.value.accent }, barMaxWidth: 16 }]
  });
  // 部门消耗横向条（只含已知金额）
  const depts = analysisAmountRows(data.deptShare || []).reverse();
  deptChart?.setOption({
    grid: { left: 10, right: 70, top: 10, bottom: 20, containLabel: true },
    tooltip: {
      trigger: 'item',
      formatter: (p: any) => {
        const d = depts[p.dataIndex];
        if (!d) return '';
        const unknownText = Number(d.unknownCount) > 0 ? ` · 另有 ${d.unknownCount} 次价格未知` : '';
        return `${d.dept_name}<br/>已知消耗 ¥${Number(p.value || 0).toFixed(4)} · ${d.calls} 次${unknownText}`;
      }
    },
    xAxis: { type: 'value', axisLabel: { formatter: (v: number) => v.toFixed(2), color: ct.value.faint }, splitLine: { lineStyle: { color: ct.value.rule } } },
    yAxis: { type: 'category', data: depts.map((d: any) => d.dept_name), axisLabel: { color: ct.value.muted } },
    series: [{ type: 'bar', data: depts.map((d: any) => Number(d.cost || 0)), itemStyle: { color: ct.value.series[1] }, barMaxWidth: 16 }]
  });
};

// 切主题后按新 token 重画四张图（canvas 读不到 CSS 变量）
watch(
  () => ct.value,
  () => renderCharts()
);

/** Q7：明细导出（按当前筛选） */
const exportUsage = () => {
  // 与列表共用 buildQuery，避免两处日界口径日后漂移（批2 三审 P2）
  const { pageNum: _pn, pageSize: _ps, ...rest } = buildQuery();
  proxy?.download(
    '/ai-usage/export',
    { ...rest, caller: rest.caller || undefined, success: rest.success || undefined, beginTime: rest.beginTime, endTime: rest.endTime },
    `AI用量明细_${new Date().getTime()}.xlsx`
  );
};

/** Q5：分析报表导出（按窗口聚合） */
const exportAnalysis = () => {
  const [beginDate, endDate] = analysisRange.value || [];
  proxy?.download('/ai-usage/export-analysis', { beginDate, endDate, ...tenantParams.value }, `AI用量分析_${new Date().getTime()}.xlsx`);
};

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCharts);
  window.removeEventListener('tenant-changed', syncTenantFromGlobal);
  trendChart?.dispose();
  modelChart?.dispose();
  userChart?.dispose();
  deptChart?.dispose();
  // 卸载后再进来（keep-alive 淘汰 / 路由重建）必须重新 init：仍留 chartsInited=true 会拿到已销毁的实例
  trendChart = null;
  modelChart = null;
  userChart = null;
  deptChart = null;
  chartsInited = false;
});

onMounted(() => {
  window.addEventListener('tenant-changed', syncTenantFromGlobal);
  loadOverview();
  if (viewPerms.value.canSelectTenant) loadTenants();
  if (viewPerms.value.canViewByOperator) loadByOperator();
  if (viewPerms.value.canViewDetail) loadData();
});
</script>

<style scoped>
/* 页头一行：标题/副标题与主操作同排，窄屏自动换行 */
.dcs-ops-page :deep(.dcs-ops-header) {
  margin-bottom: 12px;
}
.dcs-ops-page :deep(.dcs-ops-header__title-row) {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.page-title {
  font-size: 18px;
  font-weight: 600;
}
.page-subtitle {
  font-size: 13px;
  color: var(--app-faint);
  margin-top: 4px;
}
.filter-row {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
/* Q4-1：概览与按人汇总卡（壳层用既有 ui-kpi-strip / ui-table 规范，不新增色值） */
.usage-overview-card,
.operator-card {
  margin-bottom: 12px;
  min-width: 0;
}
.usage-overview-card :deep(.el-card__body),
.operator-card :deep(.el-card__body) {
  padding: 16px;
}
.usage-overview-strip {
  margin-top: 0;
}
.usage-overview-strip .ui-kpi__value {
  overflow-wrap: anywhere;
}
.usage-member-hint {
  margin: 10px 0 0;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 1.6;
}
.status-text {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  line-height: 1.4;
  color: var(--app-faint);
  white-space: nowrap;
}
.status-text--success {
  color: var(--app-success-text, var(--el-color-success));
}
.status-text--danger {
  color: var(--app-danger-text, var(--el-color-danger));
}
.status-dot {
  flex: 0 0 auto;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
}
.usage-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 0;
  color: var(--app-muted);
  font-size: 13px;
}
.usage-state .ui-error {
  margin: 0;
}
.operator-head {
  justify-content: flex-start;
}
.section-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--app-text);
}
.usage-hint {
  color: var(--app-faint);
  font-size: 12px;
}
.operator-tenant {
  width: 240px;
  max-width: 100%;
}
.tenant-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
  padding: 12px 16px;
  border: 1px solid var(--app-rule);
  border-radius: 8px;
  background: var(--app-surface);
}
.operator-table {
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: var(--app-surface);
  --el-table-row-hover-bg-color: var(--app-raised);
  --el-table-header-text-color: var(--app-faint);
  --el-table-text-color: var(--app-muted);
}
/* ≤992 按人汇总走卡片（4 列在 390 宽会只剩两列可见），与调用明细同一套卡片件 */
.operator-mobile-meta b {
  font-weight: 600;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
/* 调用方成本：一个连通带 + 1px 分隔，不再做四宫格磁贴（契约 §2.3） */
.caller-overview-card {
  margin-bottom: 0;
}
.caller-overview-card :deep(.el-card__body) {
  padding: 16px;
}
.caller-strip {
  grid-auto-flow: row;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 1px;
  margin-top: 0;
  background: var(--app-rule);
}
/* U-06(2026-10-26 拍板A)：≤992 跟 ui-kpi-strip 同步两列。scoped auto-fit(窄档算出 3 列) 会撞上
   全局「奇数末项拉满整行」规则——第 3 项被拽到第二行满宽，首行第三格露出 1px 缝底色的灰块；
   两列 + 拉满规则对 3/4 项都不留空格（3=2+1 满宽、4=2+2） */
@media (max-width: 992px) {
  .caller-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.caller-strip .ui-kpi {
  border: 0;
  background: var(--app-surface);
  padding: 14px 16px;
}
/* 375：明细表在容器内横滚，父链 min-width:0 防整页溢出 */
.usage-table-wrap {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
}
/* 手机卡片同步失败浅红底，同一份数据两种呈现别两套口径 */
.usage-card--fail {
  background-color: var(--dcs-pill-neg-bg);
}

.usage-caller {
  width: 130px;
}

.usage-status {
  width: 100px;
}

.usage-scene {
  width: 120px;
}

.usage-config {
  width: 110px;
}

/* 题1：表内配置尾号——等宽、弱化，点一下复制 */
.cfg-id {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  color: var(--app-faint);
  cursor: pointer;
  border-bottom: 1px dashed var(--app-rule);
}
.cfg-id:hover {
  color: var(--app-muted);
}

.usage-range {
  width: 250px;
}

/* 2026-10-30 题15：失败行浅红底（用负向淡底令牌，深色下同样成立）；悬停也保持色调 */
.usage-table-wrap :deep(.el-table__body tr.usage-row--fail > td.el-table__cell),
.usage-table-wrap :deep(.el-table__body tr.usage-row--fail:hover > td.el-table__cell) {
  background-color: var(--dcs-pill-neg-bg);
}

.usage-table-wrap :deep(.usage-detail-table) {
  /* 默认可见列宽合计 1120px（低价值列进列设置默认收起），表格随容器自适应；
     列设置全开时在 .usage-table-wrap 内横滚，不动固定列 */
  /* 只覆盖 EP 表格 CSS 变量，不重写组件（契约 §2.5） */
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: var(--app-surface);
  --el-table-row-hover-bg-color: var(--app-raised);
  --el-table-header-text-color: var(--app-faint);
  --el-table-text-color: var(--app-muted);
}
.dcs-ops-page :deep(.el-tabs__content),
.dcs-ops-page :deep(.el-tab-pane) {
  min-width: 0;
}
.cost-zero {
  color: var(--app-faint);
}
.fee-rate {
  display: block;
  color: var(--app-faint);
  font-size: 12px;
  line-height: 16px;
}
.error-ellipsis {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 业务批5 Q6-A：列头 ⓘ 信息钮——悬浮给 Token/场景的术语人话解释 */
.col-info {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  border: 1px solid var(--el-border-color);
  color: var(--el-text-color-secondary);
  font-size: 11px;
  line-height: 1;
  cursor: help;
  vertical-align: 2px;
  margin-left: 3px;
}
/* ===== AI 缺口批 Q5：用量分析页签 ===== */
.usage-tabs {
  background: transparent;
}
.analysis-card {
  margin-bottom: 12px;
}
.analysis-filter {
  justify-content: flex-start;
}
.analysis-summary {
  margin-left: auto;
  display: flex;
  gap: 18px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.analysis-summary b {
  color: var(--el-text-color-primary);
  font-size: 14px;
}
.chart-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-regular);
  margin: 10px 0 6px;
}
.chart {
  width: 100%;
  height: 300px;
}
.chart-lg {
  height: 320px;
}

/* 2026-12-26 Q6-1：筛选一条 + 更多筛选弹层（沿用 --app-* / --dcs-* 令牌） */
.more-filter-trigger-wrap {
  display: inline-flex;
  align-items: center;
}
.more-filter-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  margin-left: 4px;
  padding: 0 4px;
  border-radius: var(--dcs-pill-radius);
  background: var(--el-color-primary);
  color: var(--el-color-white);
  font-size: var(--dcs-font-xs);
  line-height: 1;
}
.more-filter-panel {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-md);
}
.more-filter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--dcs-space-md);
}
.more-filter-grid :deep(.el-form-item) {
  margin-bottom: 0;
  margin-right: 0;
  min-width: 0;
}
.more-filter-grid :deep(.el-select),
.more-filter-grid :deep(.el-input),
.more-filter-grid :deep(.el-date-editor) {
  width: 100%;
}
.more-filter-date {
  grid-column: 1 / -1;
}
.more-filter-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--dcs-space-sm);
}
@media (max-width: 640px) {
  .more-filter-grid {
    grid-template-columns: 1fr;
  }
}
</style>
