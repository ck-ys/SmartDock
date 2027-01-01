<template>
  <div class="dcs-ops-page ai-config-page">
    <OperationsPageHeader title="AI 模型与钥匙" subtitle="管理 AI 模型配置、厂商接入与加密钥匙；保存即对助手生效">
      <template #actions>
        <el-button plain icon="DataAnalysis" @click="goUsageDetail">用量明细</el-button>
        <el-button icon="Refresh" @click="getList">刷新</el-button>
      </template>
    </OperationsPageHeader>

    <!-- 批5(Q7) 三页签 → 批1015c Q1 两页签 IA——模型配置(默认)/价格目录（「默认模型」页签撤下,
         换默认入口分家：助手对话=「AI 助手管理 → 模型选择」、后台 AI=「用户画像 → 画像设置」（批2 Q4 搬家））;
         用量明细整页外迁 ai-usage(页头按钮直达);
         菜单IA重组批3(2026-10-16) 识别域名管理并入驻第 4 页签(原独立菜单 9100 已删,
         页签权限沿用本页菜单 9060 的 smartdock:ai:list 锚) -->
    <el-tabs v-model="activeTab" class="ai-config-tabs">
      <el-tab-pane label="模型配置" name="models">
        <!-- 增补批(2026-10-10)：K 批「当前生效模型卡」横条已撤——生效模型看默认★与卡行状态即可，
             信息不上两遍；换默认入口分家（批2 Q4）：助手对话在 AI 助手管理、后台 AI 在画像设置 -->
        <!-- 2026-12-26 拍板 Q2-1：4 个指标只在模型配置页签出现，改成一条细带；筛选收成搜索 + 筛选两个控件 -->
        <div class="metric-strip" role="list" aria-label="模型概览">
          <div v-for="m in headerMetrics" :key="m.label" class="metric-strip__item" role="listitem" :title="m.hint">
            <span class="metric-strip__label">{{ m.label }}</span>
            <b class="metric-strip__value">{{ m.value }}</b>
          </div>
        </div>
        <div class="vc-filterbar">
          <el-input
            v-model="modelSearch"
            clearable
            placeholder="搜索模型…"
            prefix-icon="Search"
            class="vc-search"
            aria-label="搜索模型或厂商"
          />
          <el-popover ref="filterPopoverRef" placement="bottom-start" :width="340" trigger="click">
            <template #reference>
              <el-button
                plain
                :type="activeFilterCount ? 'primary' : ''"
                icon="Filter"
                class="vc-filter-btn"
                @click="syncFilterDraftFromQuery"
              >
                筛选<span v-if="activeFilterCount" class="vc-filter-badge">{{ activeFilterCount }}</span>
              </el-button>
            </template>
            <div class="vc-filter-panel">
              <div class="vc-filter-grid">
                <label class="vc-filter-field">
                  <span>租户编号</span>
                  <el-input v-model="filterDraft.tenantId" placeholder="输入租户编号" clearable @keyup.enter="applyModelFilters" />
                </label>
                <label class="vc-filter-field">
                  <span>厂商</span>
                  <el-select v-model="filterDraft.provider" placeholder="全部厂商" clearable>
                    <el-option v-for="item in providerOptions" :key="item.provider" :label="item.providerName" :value="item.provider" />
                  </el-select>
                </label>
                <label class="vc-filter-field">
                  <span>用途</span>
                  <el-select v-model="filterDraft.useType" placeholder="全部类型" clearable>
                    <el-option label="AI 调用" value="CHAT" />
                    <el-option label="向量化" value="EMBEDDING" />
                  </el-select>
                </label>
                <label class="vc-filter-field">
                  <span>启用状态</span>
                  <el-select v-model="filterDraft.enabled" placeholder="全部状态" clearable>
                    <el-option label="可用" value="1" />
                    <el-option label="停用" value="0" />
                  </el-select>
                </label>
              </div>
              <div class="vc-filter-actions">
                <el-button text @click="clearModelFilters">重置</el-button>
                <el-button type="primary" @click="applyModelFilters">搜索</el-button>
              </div>
            </div>
          </el-popover>
          <span v-if="activeFilterCount" class="vc-filter-tags">
            <span class="vc-filter-tag" :title="filterSummaryText">已筛选：{{ filterSummaryText }}</span>
            <el-button link type="primary" @click="clearModelFilters">重置筛选</el-button>
          </span>
        </div>

        <!-- R1(2026-10-10 拍板A) 厂商中心：左=已接入厂商列表（真厂标+模型数+钥匙数），右=厂商详情
             （接入信息+只读钥匙摘要+模型卡行）；未接入的预设厂商走「+ 新增厂商」下拉。
             Q3-1：厂商列表 = 有模型的厂商 ∪ 有接入钥匙的厂商，删掉最后一个模型后厂商/钥匙入口仍在。
             旧表格能力全数保留：新增/一键预设/修改/删除(含勾选批量)/启停/默认/连通测试/批量健康
             检查/参数——通过卡片操作与「更多」菜单可达 -->
        <ListState v-if="loadError" :error="true" @retry="getList" />
        <div v-else v-loading="loading" class="vendor-center">
          <aside class="vc-nav">
            <!-- Q2-1：≤992px 左栏退化成厂商下拉 + 卡片列表（不横向溢出），新增厂商仍可达 -->
            <div class="vc-nav-mobile">
              <el-select
                :model-value="activeGroup?.provider || ''"
                filterable
                placeholder="选择厂商"
                aria-label="选择厂商"
                class="vc-vendor-select"
                @change="selectVendor"
              >
                <el-option v-for="g in vendorGroups" :key="g.provider" :label="mobileVendorLabel(g)" :value="g.provider" />
              </el-select>
              <el-dropdown v-hasPermi="['smartdock:ai:add']" trigger="click" @command="handleQuickAdd">
                <el-button type="primary" plain icon="Plus">新增厂商</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item v-for="item in providerOptions" :key="item.provider" :command="item.provider">
                      <ProviderLogo :provider="item.provider" :size="16" style="margin-right: 8px; vertical-align: -3px" />
                      {{ item.providerName }}
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
            <div class="vc-nav-head">
              <span>厂商</span>
              <span class="vc-nav-count">{{ vendorGroups.length }}</span>
            </div>
            <div class="vc-nav-list">
              <div
                v-for="g in vendorGroups"
                :key="g.provider"
                class="vc-nav-item"
                :class="{ 'is-active': g.provider === activeGroup?.provider }"
                role="button"
                tabindex="0"
                @click="selectVendor(g.provider)"
                @keydown.enter="selectVendor(g.provider)"
              >
                <ProviderLogo :provider="g.provider" :size="26" />
                <div class="vc-nav-main">
                  <div class="vc-nav-name" :title="getProviderName(g.provider)">{{ getProviderName(g.provider) }}</div>
                  <div class="vc-nav-meta">{{ vendorNavMetaText(g) }}</div>
                  <div class="vc-nav-status">{{ vendorStatusOf(g) }}</div>
                </div>
                <!-- 8+=B(2026-10-15)：钥匙健康角标——不点开钥匙管理也能扫一眼每家厂商几把钥匙、健康与否 -->
                <el-tooltip v-if="keyBadgeOf(g).total > 0" :content="keyBadgeOf(g).tip" placement="top">
                  <span class="ui-pill vc-key-chip" :class="keyPillClass(keyBadgeOf(g).level)">
                    <el-icon class="vc-key-icon" aria-hidden="true"><Key /></el-icon>{{ keyBadgeOf(g).own }}{{ keyBadgeOf(g).others ? '+' + keyBadgeOf(g).others : '' }}
                  </span>
                </el-tooltip>
                <el-tooltip :content="vendorStatusOf(g)" placement="top">
                  <span class="vc-dot" aria-hidden="true"></span>
                </el-tooltip>
              </div>
            </div>
            <div v-if="accessKeysError || accessKeysPartial" class="vc-nav-error">
              <span>{{ accessKeysError ? '钥匙列表暂时取不到' : '部分租户的钥匙没取到，角标和计数可能偏少' }}</span>
              <el-button link type="primary" size="small" @click="loadAccessOverview()">重试</el-button>
            </div>
            <el-dropdown v-hasPermi="['smartdock:ai:add']" trigger="click" class="vc-nav-add-wrap" @command="handleQuickAdd">
              <div class="vc-nav-add" role="button" tabindex="0">
                <el-icon><Plus /></el-icon>新增厂商
              </div>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="item in providerOptions" :key="item.provider" :command="item.provider">
                    <ProviderLogo :provider="item.provider" :size="16" style="margin-right: 8px; vertical-align: -3px" />
                    {{ item.providerName }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </aside>

          <section class="vc-detail">
            <template v-if="activeGroup">
              <div class="vc-head">
                <div class="vc-head-top">
                  <ProviderLogo :provider="activeGroup.provider" :size="34" />
                  <div class="vc-head-main">
                    <div class="vc-head-name">
                      {{ getProviderName(activeGroup.provider) }}
                      <span class="ui-pill" :class="activeGroup.accessConfigured ? 'ui-pill--pos' : 'ui-pill--muted'">
                        {{ activeGroup.accessConfigured ? '已接入 ✓' : '未接入' }}
                      </span>
                      <el-tooltip :content="activeKeyBadgeTip" placement="top">
                        <span class="ui-pill" :class="keyPillClass(activeKeyBadge?.level || 'none')">{{ activeGroupKeySummary }}</span>
                      </el-tooltip>
                    </div>
                    <div class="vc-head-url">
                      {{ activeGroup.baseUrl || '未设置接口地址' }}
                      <template v-if="activeGroup.models.length && activeGroup.accessConfigured">
                        · 钥匙对全部 {{ activeGroup.models.length }} 个模型生效</template
                      >
                    </div>
                  </div>
                  <div v-if="activeGroup.models.length" class="vc-head-actions">
                    <!-- 业务批4 Q17-A：体检拆分——主键=全部（原行为），箭头=仅当前厂商 -->
                    <div v-if="ownerGate" v-hasPermi="['smartdock:ai:list']" class="hc-split">
                      <el-button plain :loading="healthCheckLoading" icon="SetUp" class="hc-main" @click="handleHealthCheck()"
                        >测试连接</el-button
                      >
                      <el-dropdown trigger="click" @command="onHealthCheckCommand">
                        <el-button plain :loading="healthCheckLoading" icon="ArrowDown" class="hc-caret" aria-label="仅测试当前厂商" />
                        <template #dropdown>
                          <el-dropdown-menu>
                            <el-dropdown-item command="scoped">
                              仅测试「{{ getProviderName(activeGroup.provider) }}」（{{ activeGroup.models.length }} 条）
                            </el-dropdown-item>
                          </el-dropdown-menu>
                        </template>
                      </el-dropdown>
                    </div>
                    <el-button v-hasPermi="['smartdock:ai:add']" type="primary" icon="Plus" @click="handleQuickAdd(activeGroup.provider)"
                      >添加模型</el-button
                    >
                    <!-- 2026-12-09 Q3-1：厂商卡头部「⋯」→ 删除这个厂商…（整厂删模型+钥匙；0 模型有钥匙也可删） -->
                    <el-dropdown v-hasPermi="['smartdock:ai:remove']" trigger="click" @command="onVendorMoreCommand">
                      <el-button plain icon="MoreFilled" aria-label="厂商更多操作" title="厂商更多操作" />
                      <template #dropdown>
                        <el-dropdown-menu>
                          <el-dropdown-item command="delete" class="vc-danger-item">删除这个厂商…</el-dropdown-item>
                        </el-dropdown-menu>
                      </template>
                    </el-dropdown>
                  </div>
                </div>
                <div class="vc-head-meta">
                  <!-- 厂商级余额一处显示替代逐卡重复 -->
                  <div v-if="activeGroup.balanceRow" class="vc-head-balance">
                    <span class="vc-bal-label">余额</span>
                    <el-tooltip :content="balanceTooltip(activeGroup.balanceRow.configId) + '（厂商级一处查询）'" placement="top">
                      <span class="vc-balance" :class="'bal-' + balanceTagType(activeGroup.balanceRow.configId)">
                        <el-icon v-if="!balanceResults[activeGroup.balanceRow.configId]" class="is-loading"><Loading /></el-icon>
                        {{ balanceText(activeGroup.balanceRow.configId) }}
                      </span>
                    </el-tooltip>
                  </div>
                  <!-- 2026-12-17 模型倍率板 Q2-1：展示用倍率（每租户每厂商一个值，多把钥匙共用）
                       2026-12-31 定价优化批 D15：旧框与定价中心同名易混，改名并写清不参与扣费 -->
                  <div v-if="activeGroupKeysTenantId" class="vc-head-rate">
                    <span class="vc-bal-label">展示用倍率（不参与扣费）</span>
                    <el-input-number
                      v-model="providerRateValue"
                      :min="0.01"
                      :max="100"
                      :step="0.05"
                      :precision="2"
                      size="small"
                      controls-position="right"
                      :disabled="!canEditProviderRate || providerRateLoading"
                      style="width: 112px"
                      aria-label="展示用倍率（不参与扣费）"
                    />
                    <el-button
                      v-if="canEditProviderRate"
                      size="small"
                      type="primary"
                      :loading="providerRateSaving"
                      :disabled="providerRateLoading"
                      @click="onSaveProviderRate"
                      >保存</el-button
                    >
                    <span
                      class="vc-rate-tip"
                      :title="activeGroupTenants.length > 1 ? '该厂商组含多个单位，倍率按当前选中单位保存' : ''"
                      >仅作展示，实际扣费按定价中心的三层倍率只取一层 · 多把钥匙共用</span
                    >
                  </div>
                </div>
              </div>

              <!-- Q2-1：模型配置页只显示只读钥匙摘要（数据来自统一并集），启停/编辑/删除/查余额统一去「钥匙管理」 -->
              <div class="vc-keys-ro">
                <div class="vc-keys-ro-head">
                  <b>API 钥匙</b>
                  <span v-if="accessKeysLoading" class="vc-keys-ro-muted">正在读取钥匙…</span>
                  <span v-else-if="accessKeysError" class="vc-keys-ro-muted">
                    钥匙列表暂时取不到
                    <el-button link type="primary" size="small" @click="loadAccessOverview()">重试</el-button>
                  </span>
                  <template v-else-if="activeGroupKeyRows.length">
                    <span class="vc-keys-ro-summary">{{ activeGroupKeySummary }}</span>
                    <span class="ui-pill" :class="probeTonePillClass(activeGroupKeyProbe.tone)">{{ activeGroupKeyProbe.text }}</span>
                  </template>
                  <span v-else class="vc-keys-ro-muted">还没有钥匙</span>
                  <el-button class="vc-keys-ro-go" size="small" type="primary" plain @click="goProviderKeys">去钥匙管理</el-button>
                </div>
                <div v-if="!accessKeysLoading && !accessKeysError && activeGroupKeyRows.length" class="vc-keys-ro-list">
                  <div v-for="k in activeGroupKeyRows" :key="String(k.tenantId) + '|' + String(k.id)" class="vc-keys-ro-row">
                    <span class="vc-keys-ro-name">
                      {{ k.label || '未命名钥匙' }}
                      <span v-if="k.primary" class="ui-pill ui-pill--muted">主钥匙</span>
                    </span>
                    <code class="keys-mask">{{ k.apiKeyMask || '—' }}</code>
                    <span class="ui-pill" :class="k.enabled === '0' ? 'ui-pill--muted' : 'ui-pill--pos'">{{
                      k.enabled === '0' ? '已停用' : '启用中'
                    }}</span>
                    <span class="vc-keys-ro-probe" :class="{ 'is-bad': k.balanceStatus === 'FAILED' }">{{ keyProbeLabel(k) }}</span>
                    <span class="vc-keys-ro-bal" :title="keyBalanceHint(k)">{{ keyBalanceLabel(k) }}</span>
                  </div>
                </div>
              </div>

              <!-- Q3-1：0 模型但有钥匙的厂商仍保留：空态 + 添加模型 / 删除这个厂商…（钥匙仍可在下方只读摘要/钥匙管理处理） -->
              <div v-if="!activeGroup.models.length" class="vc-empty-vendor">
                <h3 class="vc-empty-title">{{ getProviderName(activeGroup.provider) }} 还没有模型</h3>
                <div class="vc-empty-actions">
                  <el-button v-hasPermi="['smartdock:ai:add']" type="primary" icon="Plus" @click="handleQuickAdd(activeGroup.provider)"
                    >添加模型</el-button
                  >
                  <el-button v-hasPermi="['smartdock:ai:remove']" type="danger" plain @click="openVendorDelete()">删除这个厂商…</el-button>
                </div>
              </div>

              <template v-else>
                <div class="vc-toolbar">
                  <span class="vc-hint">
                    {{ vendorModels.length }} 个模型<template v-if="modelSearch.trim()">（搜索自 {{ activeGroup.models.length }}）</template>
                    · 勾选卡片可批量删除
                  </span>
                  <span class="vc-toolbar-right">
                    <template v-if="ids.length">
                      <span class="vc-sel-count">已选 {{ ids.length }} 个</span>
                      <el-button v-hasPermi="['smartdock:ai:remove']" type="danger" plain icon="Delete" @click="handleDelete()">批量删除</el-button>
                    </template>
                  </span>
                </div>

                <el-empty v-if="!vendorModels.length" description="当前筛选下没有模型" :image-size="72" />
                <div v-else class="vc-models">
                  <div v-for="row in vendorModels" :key="row.configId" class="vc-model" :class="{ 'is-off': row.enabled !== '1' }">
                    <el-checkbox
                      :model-value="ids.includes(row.configId)"
                      class="vc-check"
                      :aria-label="'选择 ' + row.modelName"
                      @change="toggleModelSel(row.configId)"
                    />
                    <div class="vc-model-main">
                      <div class="vc-model-name">
                        <el-tooltip :content="modelRowTip(row)" placement="top">
                          <span class="vc-model-title">{{ row.modelName }}</span>
                        </el-tooltip>
                        <span class="ui-pill ui-pill--muted">{{ formatContext(row.contextWindow) }} 上下文</span>
                        <el-tooltip :content="(priceText(row) || '价格未设置') + ' · 展示倍率 ' + formatFinalMultiplier(row)" placement="top">
                          <span class="ui-pill" :class="row.free === true ? 'ui-pill--pos' : 'ui-pill--muted'">{{
                            row.free === true ? '免费' : '按量'
                          }}</span>
                        </el-tooltip>
                        <span v-if="row.isDefault === '1'" class="ui-pill ui-pill--warn">默认</span>
                        <span v-if="row.enabled !== '1'" class="ui-pill ui-pill--muted">已停用</span>
                      </div>
                    </div>
                    <div class="vc-model-actions">
                      <el-switch
                        :model-value="row.enabled === '1'"
                        size="small"
                        v-hasPermi="['smartdock:ai:edit']"
                        :loading="togglingId === row.configId"
                        :aria-label="row.enabled === '1' ? '停用模型' : '启用模型'"
                        :before-change="() => handleToggleEnabled(row)"
                      />
                      <el-button v-hasPermi="['smartdock:ai:edit']" link type="primary" icon="Edit" @click="handleUpdate(row)">编辑</el-button>
                      <el-dropdown trigger="click" @command="(cmd) => onModelMoreCommand(cmd, row)">
                        <el-button link type="primary">更多</el-button>
                        <template #dropdown>
                          <el-dropdown-menu>
                            <el-dropdown-item v-hasPermi="['smartdock:ai:edit']" command="test">连通测试</el-dropdown-item>
                            <el-dropdown-item v-hasPermi="['smartdock:ai:edit']" command="default" :disabled="row.isDefault === '1'"
                              >设为默认</el-dropdown-item
                            >
                            <el-dropdown-item v-hasPermi="['smartdock:ai:remove']" command="delete" divided class="vc-danger-item">删除模型</el-dropdown-item>
                          </el-dropdown-menu>
                        </template>
                      </el-dropdown>
                    </div>
                  </div>
                </div>
              </template>
            </template>
            <el-empty v-else description="暂无模型配置——点左侧「新增厂商」开始" :image-size="90" />
          </section>
        </div>
        <p class="page-foot-hint">
          要换默认模型：助手对话去「管理 → 规则与预算 → 模型选择」；后台 AI 沿用本页「默认」标记做接口回退兜底<template v-if="canEnterWorkbench"
            >，也可在
            <router-link class="page-foot-link" :to="{ path: '/agent/settings', query: { s: 'model' } }">工作台 → 设置 → 模型设置</router-link>
            维护厂商与模型</template
          >。
        </p>
      </el-tab-pane>

      <!-- 批5(Q7) 三页签 → 业务反馈批1015c Q1(拍板A) 两页签：「默认模型」页签撤下——
           换默认入口分家：助手对话默认在「管理 → 规则与预算 → 模型选择」卡；后台 AI 默认（画像/
           评分等）已整体搬进「用户画像 → 画像设置」（批2 Q4 搬家，2026-10-16）；
           本页接口默认★只作回退兜底（卡行新增时
           仍可标★，解析链 is_default→update_time 兼容存量不动） -->
      <!-- 批5(Q7): 价格目录从抽屉升级为页签 -->
      <el-tab-pane label="价格目录" name="prices" lazy>
        <div class="price-toolbar">
          <el-button v-hasPermi="['smartdock:ai:add']" type="primary" plain icon="Plus" @click="openPriceDialog()">新增价格</el-button>
          <el-button v-hasPermi="['smartdock:ai:edit']" icon="Download" :loading="priceSyncing" @click="onSyncModelsDev">
            从 models.dev 同步
          </el-button>
          <el-button v-hasPermi="['smartdock:ai:edit']" icon="Upload" @click="openImportDialog">JSON 导入</el-button>
          <el-button icon="Refresh" @click="loadPriceList">刷新</el-button>
          <span class="price-toolbar-hint"
            >官方价来自 models.dev（同步不覆盖手工行）；钱包只支持人民币结算，其他币种的模型暂不参与结算</span
          >
        </div>
        <div class="price-table-wrap">
          <el-table v-loading="priceLoading" :data="priceList" class="ui-table">
            <el-table-column label="租户" prop="tenantId" width="150" show-overflow-tooltip>
              <template #default="{ row }">
                <span>{{ priceTenantLabel(row.tenantId, tenantNameOf(String(row.tenantId || '')), myTenantId) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="厂商" prop="provider" width="100">
              <template #default="{ row }">{{ getProviderName(row.provider) }}</template>
            </el-table-column>
            <el-table-column label="模型" prop="modelName" min-width="150" show-overflow-tooltip />
            <!-- N1 回修（视觉复核）：来源列前移到模型右边——表格横向超宽时，「这条价是哪来的」
                 是判断能不能被同步覆盖的关键信息，不能藏在滚动条后面 -->
            <el-table-column label="价格来源" width="120" align="center">
              <template #default="{ row }">
                <el-tooltip :content="priceSourceTip(row)" placement="top">
                  <span class="ui-pill" :class="pillOf(priceSourceTagType(row))">{{ priceSourceLabel(row) }}</span>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column label="币种" prop="currency" width="80" align="center">
              <template #default="{ row }">{{ currencyLabel(row.currency) }}</template>
            </el-table-column>
            <el-table-column label="输入/1M" width="100" align="right">
              <template #default="{ row }">{{ Number(row.inputPricePerMillion || 0).toFixed(6) }}</template>
            </el-table-column>
            <el-table-column label="缓存输入/1M" width="112" align="right">
              <template #default="{ row }">{{ Number(row.cachedInputPricePerMillion || 0).toFixed(6) }}</template>
            </el-table-column>
            <el-table-column label="输出/1M" width="100" align="right">
              <template #default="{ row }">{{ Number(row.outputPricePerMillion || 0).toFixed(6) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100" align="center">
              <template #default="{ row }">
                <span class="ui-pill" :class="priceStatusMeta(row).tone === 'pos' ? 'ui-pill--pos' : 'ui-pill--muted'">{{
                  priceStatusMeta(row).label
                }}</span>
              </template>
            </el-table-column>
            <el-table-column label="来源" prop="sourceUrl" min-width="130" show-overflow-tooltip />
            <el-table-column label="操作" width="100" align="center">
              <template #default="{ row }">
                <el-button v-hasPermi="['smartdock:ai:edit']" link type="primary" icon="Edit" @click="openPriceDialog(row)" />
                <el-button v-hasPermi="['smartdock:ai:remove']" link type="danger" icon="Delete" @click="handleDeletePrice(row)" />
              </template>
            </el-table-column>
            <template #empty>
              <div class="ui-empty">
                <p class="ui-empty__title">还没有价格数据</p>
                <p class="ui-empty__hint">点「从 models.dev 同步」或「新增价格」后，模型成本会在这里逐行列出</p>
              </div>
            </template>
          </el-table>
        </div>
        <pagination
          v-show="priceTotal > 0"
          v-model:page="priceQuery.pageNum"
          v-model:limit="priceQuery.pageSize"
          :total="priceTotal"
          @pagination="loadPriceList"
        />
      </el-tab-pane>

      <!-- 业务反馈批1015b Q5/Q1/Q6：钥匙管理独立页签（表格为主 + 抽屉表单）——
           替换原 820px 弹窗：列表可扫读、新增有独立入口、编辑进抽屉有标题有返回、厂商/租户可切 -->
      <el-tab-pane label="钥匙管理" name="keys" lazy>
        <div class="keys-toolbar">
          <el-select v-model="keysProvider" filterable style="width: 190px" placeholder="厂商" @change="onKeysProviderChange">
            <el-option v-for="item in keysVendorOptions" :key="item.provider" :label="item.label" :value="item.provider" />
          </el-select>
          <el-select v-model="keysTenantId" filterable style="width: 250px" placeholder="看哪个租户" @change="onKeysFilterChange">
            <el-option v-if="keysTenantOptions.length > 1" :value="KEYS_ALL_TENANTS" label="全部租户（与角标同口径）" />
            <el-option v-for="t in keysTenantOptions" :key="t.tenantId" :label="tenantLabel(t)" :value="t.tenantId" />
          </el-select>
          <span class="keys-summary">{{ keysSummary }}</span>
          <el-button v-if="keysError" link type="primary" @click="reloadKeysView()">重试</el-button>
          <div class="keys-toolbar-actions">
            <el-button v-hasPermi="['smartdock:ai:edit']" type="primary" icon="Plus" @click="onAddKeyForm()">新增钥匙</el-button>
            <el-button v-if="ownerGate" v-hasPermi="['smartdock:ai:query']" :loading="balanceRefreshingAll" @click="onRefreshAllBalances">全部查余额</el-button>
          </div>
        </div>

        <div class="keys-table-wrap">
          <el-table v-loading="keysLoading" :data="keyList" class="ui-table">
            <el-table-column v-if="keysTenantOptions.length > 1" label="租户" min-width="150">
              <template #default="{ row }">
                <span>{{ tenantNameOf(String(row.tenantId)) }}</span>
                <span v-if="String(row.tenantId) === myTenantId" class="ui-pill ui-pill--muted ml-1">本租户</span>
              </template>
            </el-table-column>
            <el-table-column label="启用" width="70" align="center">
              <template #default="{ row }">
                <el-tooltip :content="lastKeyTip(row)" :disabled="!lastKeyTip(row)" placement="top">
                  <span class="keys-switch-wrap">
                    <el-switch
                      :model-value="row.enabled !== '0'"
                      :aria-label="(row.label || '钥匙') + ' 启停'"
                      :disabled="isLastEnabledKey(row)"
                      v-hasPermi="['smartdock:ai:edit']"
                      @change="onToggleKey(row)"
                    />
                  </span>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column label="名称" min-width="170">
              <template #default="{ row }">
                <span class="keys-name">{{ row.label || '未命名钥匙' }}</span>
                <span v-if="row.primary" class="ui-pill ui-pill--muted">主钥匙</span>
                <span v-if="row.enabled === '0'" class="ui-pill ui-pill--muted">已停用</span>
              </template>
            </el-table-column>
            <el-table-column label="密钥" width="150">
              <template #default="{ row }">
                <code class="keys-mask">{{ row.apiKeyMask || '—' }}</code>
              </template>
            </el-table-column>
            <el-table-column label="余额" width="130" align="right">
              <template #default="{ row }">
                <span
                  :class="{ 'keys-zero': isKeyBalanceZero(row), 'keys-muted': keyBalanceLabel(row) === '—' }"
                  :title="keyBalanceHint(row)"
                  >{{ keyBalanceLabel(row) }}</span
                >
              </template>
            </el-table-column>
            <el-table-column label="探测状态" width="190">
              <template #default="{ row }">
                <span :class="{ 'keys-fail': row.balanceStatus === 'FAILED' }">{{ keyProbeDetail(row) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="180" align="center">
              <template #default="{ row }">
                <el-button v-hasPermi="['smartdock:ai:edit']" link type="primary" size="small" @click="onEditKey(row)">编辑</el-button>
                <el-button v-if="ownerGate" v-hasPermi="['smartdock:ai:query']" link type="primary" size="small" :loading="balanceRefreshingId === row.id" @click="onRefreshKeyBalance(row)"
                  >查余额</el-button
                >
                <el-tooltip :content="lastKeyTip(row)" :disabled="!lastKeyTip(row)" placement="top">
                  <span>
                    <el-button
                      link
                      type="danger"
                      size="small"
                      v-hasPermi="['smartdock:ai:remove']"
                      :disabled="isLastEnabledKey(row)"
                      @click="onDeleteKey(row)"
                      >删除</el-button
                    >
                  </span>
                </el-tooltip>
              </template>
            </el-table-column>
            <template #empty>
              <div v-if="keysError" class="ui-empty is-error">
                <p class="ui-empty__title">钥匙列表暂时取不到</p>
                <p class="ui-empty__hint">这不是「还没有钥匙」，是这次没取到——重试一下，还不行看右上角网络或后端。</p>
                <div class="ui-empty__actions">
                  <el-button link type="primary" @click="reloadKeysView()">重试</el-button>
                </div>
              </div>
              <div v-else class="ui-empty">
                <p class="ui-empty__title">还没有配置钥匙</p>
                <p class="ui-empty__hint">{{ keysEmptyText }}</p>
              </div>
            </template>
          </el-table>
        </div>
        <div class="keys-footnote">
          余额为厂商账户快照：手动刷新即时更新，每天 04:30
          自动刷新；多把钥匙自动轮询分摊限流，失败/余额耗尽自动切下一把，改动立即生效于该厂商全部模型。
        </div>
      </el-tab-pane>

      <!-- 多把钥匙批（2026-11-26 Q1=1）：搜索独立成第五个页签。
           为什么搬出来：搜索不是模型（没有模型名/对话格式/上下文窗口），塞在「钥匙管理」里
           语义就是错的；而且排在模型钥匙表下面 169px（390 下 294px），用户要滚才看得到，
           两者表格又长得一样，实测有人点成了「新增模型钥匙」。独立页签点一下就直达。 -->
      <el-tab-pane label="联网搜索" name="search" lazy>
        <div class="search-sec">
          <div class="search-sec-head">
            <b>联网搜索</b>
            <span class="search-sec-note">
              可以挂多把钥匙：系统轮流使用，某把被限流/欠费/余额为 0 时自动跳过换下一把。余额是厂商账户里的钱（元，能自动查）；资源包是买来的次数（厂商没接口，按「你填总量 + 系统每搜一次减一」估算，以厂商后台为准）
            </span>
            <el-button v-hasPermi="['smartdock:ai:edit']" type="primary" icon="Plus" @click="openSearchEdit()">新增搜索服务</el-button>
          </div>
          <div class="search-tblwrap">
          <el-table v-loading="searchLoading" :data="searchRows" class="ui-table" :empty-text="'还没接入搜索服务——联网搜索会用系统参数里的 key（如果有）'">
            <el-table-column label="启用" width="70" align="center">
              <template #default="{ row }">
                <el-switch
                  :model-value="row.enabled !== '0'"
                  :aria-label="(row.label || '搜索服务') + ' 启停'"
                  v-hasPermi="['smartdock:ai:edit']"
                  @change="onToggleSearch(row)"
                />
              </template>
            </el-table-column>
            <el-table-column label="名称" min-width="170">
              <template #default="{ row, $index }">
                <span class="keys-name">{{ row.label || providerNameOfSearch(row.provider) }}</span>
                <!-- 多把钥匙 Q2=1：第 1 把（最先建）= 主钥匙，标出来免得管理员不知道谁打头阵 -->
                <span class="ui-pill ui-pill--muted">{{ $index === 0 ? '第 1 把 · 主钥匙' : '第 ' + ($index + 1) + ' 把' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="密钥" min-width="150">
              <template #default="{ row }">
                <code v-if="row.hasKey" class="keys-mask">{{ row.apiKeyMask || '****' }}</code>
                <span v-else class="keys-mask keys-mask-empty">未填</span>
              </template>
            </el-table-column>
            <el-table-column label="余额 / 资源包" min-width="190">
              <template #default="{ row }">
                <!-- 两套口径分开写：账户余额（元，自动查）+ 资源包次数（估算） -->
                <div class="search-bal">
                  <span v-if="row.balanceStatus === 'OK' && row.balanceAmount != null">
                    ￥{{ Number(row.balanceAmount).toFixed(2) }}
                  </span>
                  <span v-else-if="row.balanceStatus === 'ERROR'" class="search-bal-bad">查不到</span>
                  <span v-else-if="row.balanceStatus === 'UNSUPPORTED'" class="search-bal-dash">—</span>
                  <span v-else class="search-bal-dash">未查</span>
                  <span v-if="row.packTotal != null" class="search-pack">
                    包 {{ packLeftText(row) }}<template v-if="row.packExpireAt"> · {{ row.packExpireAt }} 止</template>
                    <span class="search-pack-tag">估算</span>
                  </span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="当前状态" width="150">
              <template #default="{ row }">
                <!-- 多把钥匙 Q3=1：余额查到是 0 且刚查过的会被系统跳过，界面上要说清 -->
                <span v-if="isSearchKeySkipped(row)" class="ui-pill ui-pill--neg">余额 0 · 暂不使用</span>
                <span v-else-if="row.enabled === '0'" class="ui-pill ui-pill--muted">已停用</span>
                <span v-else class="ui-pill ui-pill--pos">正常使用</span>
              </template>
            </el-table-column>
            <el-table-column label="最近查询" width="150">
              <template #default="{ row }">
                <span class="search-checked">{{ row.balanceCheckedAt || '还没查过' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="190" align="center" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" :loading="searchRefreshingId === row.id" @click="onRefreshSearch(row)">
                  查余额
                </el-button>
                <el-button v-hasPermi="['smartdock:ai:edit']" link type="primary" size="small" @click="openSearchEdit(row)">
                  编辑
                </el-button>
                <el-button v-hasPermi="['smartdock:ai:edit']" link type="danger" size="small" @click="onRemoveSearch(row)">
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          </div>
          <div class="keys-footnote">
            余额由厂商接口实时查询；资源包次数厂商没有提供查询接口，这里是本地估算——如果你们在厂商后台或别的系统也直接用了，这里可能偏乐观。
          </div>
        </div>
      </el-tab-pane>
      <el-tab-pane label="识别域名" name="domains" lazy>
        <!-- 权限对齐后端锚 smartdock:ai:list（与菜单 9060 同串；smartdock:ai-doc-domain:* 系审查回修，全库无此串） -->
        <DocDomainPanel v-hasPermi="['smartdock:ai:list']" />
      </el-tab-pane>
    </el-tabs>

    <!-- 2026-12-27 Q3-1：按「给厂商再加一个模型」的走法重排——模型厂商 + 租户编号 → 模型名称 + 获取模型 → 使用类型 + 接口格式 →
         两个折叠「接入设置」「参数与计费（高级）」→ 可用性 + 备注。字段一个不少，保存仍走原接口、校验不变；编辑模式共用同一套 v-if/联动。 -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.title"
      width="min(980px, calc(100vw - 32px))"
      append-to-body
      class="ai-config-dialog"
    >
      <el-form ref="configFormRef" :model="form" :rules="rules" label-width="110px">
        <el-row :gutter="20">
          <el-col :xs="24" :span="12">
            <el-form-item label="模型厂商" prop="provider">
              <el-select v-model="form.provider" placeholder="请选择模型厂商" style="width: 100%" @change="applyPreset">
                <el-option v-for="item in providerOptions" :key="item.provider" :label="item.providerName" :value="item.provider" />
              </el-select>
              <!-- 快刀批 Q9：选 MiniMax 提醒先申请钥匙（钥匙管理里没有 MiniMax 钥匙时选完也跑不通） -->
              <div v-if="form.provider === 'MINIMAX'" class="field-hint">
                国内站接口地址已预填 api.minimax.cn；使用前需先到
                <a href="https://platform.minimax.cn" target="_blank" rel="noopener">MiniMax 开放平台</a>
                申请 API 钥匙并在此录入，否则模型会显示不可用。国际站(api.minimax.io)请改走「自定义」。
              </div>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :span="12">
            <el-form-item label="租户编号" prop="tenantId">
              <el-select
                v-model="form.tenantId"
                filterable
                remote
                reserve-keyword
                clearable
                :remote-method="remoteTenantSearch"
                :loading="tenantLoading"
                placeholder="输入租户编号模糊搜索"
                style="width: 100%"
              >
                <el-option v-for="item in tenantOptions" :key="item.tenantId" :label="tenantLabel(item)" :value="item.tenantId" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="模型名称" prop="modelName">
          <div class="model-name-row">
            <el-select
              v-model="form.modelName"
              filterable
              allow-create
              default-first-option
              placeholder="先获取模型，或手动输入模型名"
              class="model-name-select"
              @change="onModelNameChange"
            >
              <!-- 业务批4 Q16-A（2026-10-13 拍板）：免费模型置顶成组＋FREE 徽标；无免费标记时单组回落原形态 -->
              <template v-if="freeModelOptions.length > 0">
                <el-option-group :label="`免费（${freeModelOptions.length}）`">
                  <el-option v-for="item in freeModelOptions" :key="item.modelId" :label="modelLabel(item)" :value="item.modelId">
                    <span class="probe-opt-row">
                      <span class="probe-opt-name">{{ modelLabel(item) }}</span>
                      <el-tag size="small" type="success" effect="plain">FREE</el-tag>
                    </span>
                  </el-option>
                </el-option-group>
                <!-- 回修 dspro P2-8：第二组只含非免费行，标题「付费（N）」名副其实；全免费时不渲染空组 -->
                <el-option-group v-if="paidModelOptions.length > 0" :label="`付费（${paidModelOptions.length}）`">
                  <el-option v-for="item in paidModelOptions" :key="item.modelId" :label="modelLabel(item)" :value="item.modelId" />
                </el-option-group>
              </template>
              <template v-else>
                <el-option v-for="item in modelOptions" :key="item.modelId" :label="modelLabel(item)" :value="item.modelId" />
              </template>
            </el-select>
            <el-button icon="List" :loading="probeLoading.models" :disabled="isNonChatFormat" @click="handleProbeModels">获取模型</el-button>
          </div>
          <div class="field-hint">点「获取模型」从该厂商拉取可选模型（分免费 / 付费），也可以直接输入模型名</div>
          <div class="field-hint">下拉内输入即筛选；厂商报了 0 价的免费模型自动置顶并标 FREE</div>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :xs="24" :span="12">
            <el-form-item label="使用类型" prop="useType">
              <el-radio-group v-model="form.useType">
                <el-radio value="CHAT">AI 调用</el-radio>
                <el-radio value="EMBEDDING">向量化</el-radio>
              </el-radio-group>
              <div class="field-hint">AI 调用: 画像诊断、AI字段、评分、规则推荐; 向量化: Phase 4 相似用户检索</div>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :span="12">
            <el-form-item label="接口格式" prop="apiFormat">
              <!-- Q5(2026-10-23)：三种格式与主流客户端一致；非 Chat Completions 只做连通测试 -->
              <el-select v-model="form.apiFormat" style="width: 100%">
                <el-option v-for="f in apiFormats" :key="f.value" :label="f.label" :value="f.value" />
              </el-select>
              <div class="field-hint">{{ apiFormatHint }}</div>
            </el-form-item>
          </el-col>
        </el-row>

        <!-- 折叠一：接入设置（默认收起；地址/钥匙/模板/连通探测） -->
        <el-collapse v-model="accessOpen" class="ai-config-adv">
          <el-collapse-item name="access">
            <template #title>
              <span class="ai-config-adv__title">接入设置</span>
              <span class="ai-config-adv__summary">{{
                accessInfo
                  ? `地址、钥匙沿用「${getProviderName(form.provider || '')}」厂商接入 · 查询余额 · 测速`
                  : '地址、接口模板与 API 钥匙 · 查询余额 · 测速'
              }}</span>
            </template>
            <el-row :gutter="20">
              <el-col :xs="24" :span="12">
                <el-form-item label="接入模板">
                  <!-- Q5(2026-10-23)：厂商模板（2026-12-09 加 Magpie 后 21 条）=官方地址+接口格式+候选模型一次带出；
                       国内站/国际站、opencode 网关等变体都在这里，选完仍可手改 -->
                  <el-select
                    v-model="selectedTemplateId"
                    filterable
                    clearable
                    placeholder="选模板一键带出地址/格式/模型（可选）"
                    style="width: 100%"
                    @change="applyTemplate"
                  >
                    <el-option v-for="t in filteredTemplates" :key="t.templateId" :label="t.label" :value="t.templateId">
                      <span class="tpl-opt-row">
                        <span class="tpl-opt-name">{{ t.label }}</span>
                        <el-tag size="small" effect="plain" :type="t.apiFormat === 'CHAT_COMPLETIONS' ? 'info' : 'warning'">{{
                          apiFormatShort(t.apiFormat)
                        }}</el-tag>
                      </span>
                    </el-option>
                  </el-select>
                  <div v-if="activeTemplate?.note" class="field-hint">{{ activeTemplate.note }}</div>
                </el-form-item>
              </el-col>
              <el-col :xs="24" :span="12">
                <el-form-item label="Base URL" prop="baseUrl">
                  <!-- 批1：标准厂商按官方地址自动接入（applyPreset 已随厂商切换预填）；无预置地址的厂商
                       （自定义 / Magpie 本地网关）必须手填；已有厂商接入时维持只读展示（地址由接入层统一管理） -->
                  <el-input
                    v-if="providerNeedsBaseUrl(form.provider) || accessInfo"
                    v-model="form.baseUrl"
                    :disabled="!!accessInfo"
                    placeholder="请输入 OpenAI 兼容接口地址"
                  />
                  <div v-else class="field-hint">{{ form.baseUrl || presetBaseUrl(form.provider) }} · 已按厂商官方地址自动接入，无需手填</div>
                  <div v-if="accessInfo" class="field-hint">接口地址由厂商接入统一管理，如需修改请点「管理钥匙」</div>
                </el-form-item>
              </el-col>
            </el-row>
            <div v-if="apiPathPreview" class="api-path-preview">
              <span class="api-path-label">实际请求</span>
              <code>{{ apiPathPreview }}</code>
              <span v-if="isNonChatFormat" class="ui-pill ui-pill--warn">仅连通测试</span>
            </div>
            <el-row :gutter="20">
              <el-col :xs="24" :span="12">
                <!-- 批B(多模型改造): 该厂商已有接入 → 钥匙由接入层统一提供, 表单不再出现 Key 输入框 -->
                <el-form-item v-if="accessInfo" label="API Key">
                  <template #label>
                    <span class="api-key-label">
                      API Key
                      <el-tooltip
                        placement="top"
                        content="API Key 已加密存储在「厂商接入」里——同厂商加第二个模型不用再填 Key；已有密钥可直接拉取模型列表、查询余额和测速。换 Key 一处改，同厂全部模型即时生效。"
                      >
                        <el-icon class="api-key-help" aria-label="关于 API 钥匙"><QuestionFilled /></el-icon>
                      </el-tooltip>
                    </span>
                  </template>
                  <div class="access-provided">
                    <span class="ui-pill ui-pill--pos">由厂商接入统一提供 ✓</span>
                    <span class="access-mask">{{ accessInfo.apiKeyMask }}</span>
                    <el-button v-hasPermi="['smartdock:ai:edit']" link type="primary" @click="openAccessDialog()">管理钥匙</el-button>
                  </div>
                  <div class="field-hint">钥匙已加密保存在「厂商接入」里，同厂加模型不用再填；换钥匙一处改全厂生效</div>
                </el-form-item>
                <el-form-item v-else label="API Key" prop="apiKey">
                  <template #label>
                    <span class="api-key-label">
                      API Key
                      <el-tooltip
                        placement="top"
                        content="API Key 已加密存储在「厂商接入」里——同厂商加第二个模型不用再填 Key；已有密钥可直接拉取模型列表、查询余额和测速。换 Key 一处改，同厂全部模型即时生效。"
                      >
                        <el-icon class="api-key-help" aria-label="关于 API 钥匙"><QuestionFilled /></el-icon>
                      </el-tooltip>
                    </span>
                  </template>
                  <el-input v-model="form.apiKey" type="password" show-password placeholder="请输入 API Key（落库加密；本厂以后加模型不用再填）" />
                  <div v-if="form.configId && form.apiKeyMask" class="field-hint">当前密钥：{{ form.apiKeyMask }}。留空保存时沿用原密钥。</div>
                </el-form-item>
              </el-col>
            </el-row>
            <div class="probe-actions">
              <span class="probe-label">连通探测</span>
              <el-button v-if="ownerGate" v-hasPermi="['smartdock:ai:edit']" icon="Wallet" :loading="probeLoading.balance" @click="handleProbeBalance">查询余额</el-button>
              <el-button icon="Connection" :loading="probeLoading.speed" :disabled="isNonChatFormat" @click="handleProbeSpeed">测速</el-button>
              <span class="probe-tip">{{
                isNonChatFormat ? '当前接口格式仅支持保存后的连通测试（模型列表/测速按 OpenAI 兼容协议实现）' : '测速会发起一次极小模型调用'
              }}</span>
            </div>
            <el-descriptions v-if="balanceInfo || speedInfo" :column="2" border class="probe-result">
              <el-descriptions-item v-if="balanceInfo" label="余额状态">
                <span class="ui-pill" :class="balanceInfo.available ? 'ui-pill--pos' : 'ui-pill--warn'">{{ balanceInfo.message || '已返回' }}</span>
              </el-descriptions-item>
              <el-descriptions-item v-if="balanceInfo && balanceInfo.balances?.length" label="余额">
                <span v-for="item in balanceInfo.balances" :key="`${item.currency}-${item.totalBalance}`" class="mr-2">
                  {{ item.currency || 'CNY' }} {{ item.totalBalance || '-' }}
                </span>
              </el-descriptions-item>
              <el-descriptions-item v-if="speedInfo" label="测速">
                <span class="ui-pill" :class="speedInfo.success ? 'ui-pill--pos' : 'ui-pill--neg'">{{
                  speedInfo.latencyMs ? `${speedInfo.latencyMs} ms` : speedInfo.message
                }}</span>
              </el-descriptions-item>
              <el-descriptions-item v-if="speedInfo" label="模型响应" :span="2">
                <span class="probe-message">{{ speedInfo.message }}</span>
              </el-descriptions-item>
            </el-descriptions>
          </el-collapse-item>
        </el-collapse>

        <!-- 折叠二：参数与计费（高级）：模型参数 + 计费与余额 -->
        <el-collapse v-model="advancedOpen" class="ai-config-adv">
          <el-collapse-item name="advanced">
            <template #title>
              <span class="ai-config-adv__title">参数与计费（高级）</span>
              <span class="ai-config-adv__summary">模型参数 · 计费 · 积分定价</span>
              <span v-if="advancedCustomCount > 0" class="ui-pill ui-pill--warn ai-config-adv__badge">已自定义 {{ advancedCustomCount }} 项</span>
              <el-tooltip
                placement="top"
                content="这里只是各调用方的默认值：AI 助手会话按用户所选思考档即时覆盖，单发接口也可按请求带参覆盖，没传才回落到这里"
              >
                <el-icon class="ai-config-adv__info"><InfoFilled /></el-icon>
              </el-tooltip>
            </template>
            <el-divider content-position="left" class="section-title">模型参数</el-divider>
            <div class="config-section-grid">
              <div class="config-section-card">
                <div class="section-card-title">推理参数</div>
                <!-- 2026-11-11：卡片本身只占弹窗（760 上限档）的一半宽，里层再分两列，
                     110px 标签外的控件只剩 42px——「上下文」只看得见开头两个数字，
                     三个步进框只剩上下箭头。这里一律整行，控件回到 210px（与下面「思考档」同宽）。 -->
                <el-row :gutter="16">
                  <el-col :span="24">
                    <el-form-item label="上下文" prop="contextWindow">
                      <!-- 批C 回修（视觉席 P1）：值+后缀拼一起在半宽列被硬裁成「1000K（模型自」——
                           后缀信息下方 field-hint 已完整表述，输入框只留纯值 -->
                      <el-input :model-value="formatContext(form.contextWindow)" disabled />
                      <div class="field-hint">
                        模型出厂能力（自带），由能力目录按模型名自动带出，不可改
                        <span v-if="capabilityMatched" class="ui-pill ui-pill--pos ml-1">已按「{{ form.modelName }}」自动匹配</span>
                      </div>
                    </el-form-item>
                    <el-form-item label="最大输出" prop="maxTokens">
                      <el-input-number
                        v-model="form.maxTokens"
                        :min="256"
                        :max="131072"
                        :step="1024"
                        controls-position="right"
                        placeholder="留空=模型默认"
                        style="width: 100%"
                      />
                      <div class="max-tokens-chips">
                        <el-button
                          v-for="c in [4096, 16384, 65536, 131072]"
                          :key="c"
                          size="small"
                          text
                          type="primary"
                          :class="{ 'chip-on': form.maxTokens === c }"
                          @click="form.maxTokens = c"
                        >
                          {{ c >= 1024 ? c / 1024 + 'K' : c }}
                        </el-button>
                        <el-button size="small" text @click="form.maxTokens = undefined">恢复默认</el-button>
                      </div>
                      <div class="field-hint">单次回答最多吐多少 token；长报告/大表格调大，防截断</div>
                    </el-form-item>
                  </el-col>
                  <el-col :span="24">
                    <el-form-item label="温度" prop="temperature">
                      <el-input-number
                        v-model="form.temperature"
                        :min="0"
                        :max="2"
                        :step="0.1"
                        :precision="2"
                        controls-position="right"
                        style="width: 100%"
                      />
                      <div class="field-hint">采样温度，0 ~ 2</div>
                    </el-form-item>
                    <el-form-item label="超时" prop="timeoutSeconds">
                      <el-input-number v-model="form.timeoutSeconds" :min="5" :max="300" controls-position="right" style="width: 100%" />
                      <div class="field-hint">单位秒，5 ~ 300</div>
                    </el-form-item>
                  </el-col>
                </el-row>
                <el-form-item label="接口默认思考档">
                  <el-select v-model="form.reasoningEffort" placeholder="关闭（默认）" clearable style="width: 100%">
                    <el-option label="关闭（标准模式）" value="" />
                    <el-option label="Low（快速思考）" value="low" />
                    <el-option label="Medium（中等思考）" value="medium" />
                    <el-option label="High（深度思考）" value="high" />
                    <el-option label="Max（最大思考）" value="max" />
                  </el-select>
                  <div class="field-hint">
                    <el-icon class="hint-info"><InfoFilled /></el-icon>
                    只管<b>接口调用</b>没带思考参数时的默认档；AI 助手会话按用户在聊天里选的「快速 / 平衡 / 深入」即时覆盖，不读这里。
                    DeepSeek-R1/o-series 等 reasoner 模型适用，开启后温度锁定为 0。
                  </div>
                </el-form-item>
              </div>

              <div class="config-section-card">
                <div class="section-card-title">计费与余额</div>
                <el-row :gutter="16">
                  <!-- 业务批4 Q4 视觉回修：窄表单列里 9 字选项「官方价＋每次服务费」会省略号截断——计费模式独占整行 -->
                  <el-col :span="24">
                    <el-form-item label="计费模式" prop="billingMode">
                      <el-select v-model="form.billingMode" style="width: 100%" @change="syncInlinePriceForm">
                        <el-option label="官方 token 计费" value="OFFICIAL_TOKEN" />
                        <el-option label="固定单价回退" value="FIXED_PER_CALL" />
                        <!-- 业务批4 Q4-A（2026-10-13 拍板）：官方价打底＋每次调用加收固定服务费 -->
                        <el-option label="官方价＋每次服务费" value="OFFICIAL_PLUS_FEE" />
                      </el-select>
                    </el-form-item>
                  </el-col>
                  <el-col :span="24">
                    <el-form-item :label="form.billingMode === 'OFFICIAL_PLUS_FEE' ? '每次服务费' : '调用单价'" prop="unitPricePerCall">
                      <el-input-number
                        v-model="form.unitPricePerCall"
                        :precision="4"
                        :step="0.01"
                        :min="0"
                        controls-position="right"
                        style="width: 100%"
                      />
                      <div class="field-hint">{{ unitPriceHint }}</div>
                    </el-form-item>
                  </el-col>
                  <el-col :span="24">
                    <el-form-item label="服务费率" prop="serviceFeeRate">
                      <el-input-number
                        v-model="form.serviceFeeRate"
                        :precision="2"
                        :step="1"
                        :min="0"
                        :max="1000"
                        controls-position="right"
                        style="width: 100%"
                      />
                      <div class="field-hint">按官方 token 原始成本加收百分比；10 表示 +10%（仅「官方 token 计费」模式生效）</div>
                    </el-form-item>
                  </el-col>
                  <el-col :span="24">
                    <el-form-item label="余额查询" prop="balanceQueryEnabled">
                      <el-switch v-model="form.balanceQueryEnabled" active-value="1" inactive-value="0" active-text="自动" inactive-text="不查" />
                      <div class="field-hint">第三方自定义或无余额接口的厂商可关闭</div>
                    </el-form-item>
                  </el-col>
                  <el-col v-if="!hasExplicitCreditPricing" :span="24">
                    <!-- 2026-12-30 定价中心：倍率唯一入口收口到「定价中心」（平台管理员），这里只读 + 指路 -->
                    <el-form-item label="积分倍率">
                      <div class="field-hint" style="margin: 0">
                        已统一到「定价中心」维护——生效倍率 = 模型（有值）&gt; 厂商（有值）&gt; 默认 K，只取一层不相乘。
                      </div>
                      <el-button
                        v-if="billingOn && canManagePricing"
                        link
                        type="primary"
                        size="small"
                        @click="router.push('/tenant/pricing-center')"
                      >
                        去定价中心 →
                      </el-button>
                      <span v-else-if="billingOn" class="field-hint" style="margin: 0">倍率由平台管理员在「定价中心」统一维护。</span>
                      <span v-else class="field-hint" style="margin: 0">计费模块未开启，开启后由平台管理员在「定价中心」维护倍率。</span>
                    </el-form-item>
                  </el-col>
                </el-row>
              </div>

              <div class="config-section-card">
                <div class="section-card-title">积分定价</div>
                <el-row :gutter="16">
                  <el-col :span="24">
                    <el-form-item label="积分定价方式" prop="creditPricingMode">
                      <el-select v-model="form.creditPricingMode" placeholder="未填（按人民币价换算）" style="width: 100%">
                        <el-option label="未填（按人民币价换算）" value="" />
                        <el-option label="按量（每百万 token 积分）" value="TOKEN" />
                        <el-option label="按次（每次调用积分）" value="PER_CALL" />
                        <el-option label="免费（不扣积分）" value="FREE" />
                      </el-select>
                      <div v-if="hasExplicitCreditPricing" class="field-hint">
                        积分价就是最终扣分，不再乘平台系数或手工倍率；纯钱包租户仍按人民币价扣。
                      </div>
                      <div v-else class="field-hint">
                        有订阅的租户按这里的积分价扣分；留空则继续按人民币价 × 100 换算（旧模型账单不变）。纯钱包租户仍按人民币价扣。
                      </div>
                    </el-form-item>
                  </el-col>
                  <template v-if="form.creditPricingMode === 'TOKEN'">
                    <el-col :xs="24" :sm="8">
                      <el-form-item label="输入积分">
                        <el-input-number
                          v-model="form.creditInputPerMillion"
                          :min="0"
                          :step="1"
                          controls-position="right"
                          style="width: 100%"
                        />
                        <div class="field-hint">每百万输入 token 积分</div>
                      </el-form-item>
                    </el-col>
                    <el-col :xs="24" :sm="8">
                      <el-form-item label="缓存输入积分">
                        <el-input-number
                          v-model="form.creditCachedInputPerMillion"
                          :min="0"
                          :step="1"
                          controls-position="right"
                          placeholder="留空=同输入价"
                          style="width: 100%"
                        />
                        <div class="field-hint">每百万缓存命中 token 积分</div>
                      </el-form-item>
                    </el-col>
                    <el-col :xs="24" :sm="8">
                      <el-form-item label="输出积分">
                        <el-input-number
                          v-model="form.creditOutputPerMillion"
                          :min="0"
                          :step="1"
                          controls-position="right"
                          style="width: 100%"
                        />
                        <div class="field-hint">每百万输出 token 积分</div>
                      </el-form-item>
                    </el-col>
                  </template>
                  <el-col v-else-if="form.creditPricingMode === 'PER_CALL'" :span="24">
                    <el-form-item label="每次积分">
                      <el-input-number
                        v-model="form.creditPerCall"
                        :min="0"
                        :step="1"
                        controls-position="right"
                        style="width: 100%"
                      />
                      <div class="field-hint">每次调用扣多少积分</div>
                    </el-form-item>
                  </el-col>
                  <el-col v-else-if="form.creditPricingMode === 'FREE'" :span="24">
                    <div class="field-hint credit-free-hint">明确免费：有订阅的租户不扣积分，纯钱包租户也不扣人民币。</div>
                  </el-col>
                </el-row>
              </div>
            </div>

            <div v-if="form.billingMode === 'OFFICIAL_TOKEN' || form.billingMode === 'OFFICIAL_PLUS_FEE'" class="official-price-panel">
              <div class="official-price-head">
                <div>
                  <div class="official-price-title">官方 token 计费参数</div>
                  <div class="official-price-desc">用于 AI 用量明细按官方输入/缓存输入/输出 token 单价计算成本，可按租户和模型微调。</div>
                </div>
                <span class="ui-pill" :class="inlinePriceForm.priceId ? 'ui-pill--pos' : 'ui-pill--warn'">{{
                  inlinePriceForm.priceId ? '已匹配价格' : '待新增价格'
                }}</span>
              </div>
              <el-row :gutter="16">
                <el-col :xs="24" :span="12">
                  <el-form-item label="租户">
                    <el-input v-model="inlinePriceForm.tenantId" placeholder="000000 表示全局" />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :span="12">
                  <el-form-item label="币种">
                    <el-select
                      v-model="inlinePriceForm.currency"
                      filterable
                      allow-create
                      default-first-option
                      clearable
                      placeholder="自动匹配，可输入如 CNY/USD"
                      style="width: 100%"
                      @change="normalizeCurrencyInput(inlinePriceForm)"
                      @blur="normalizeCurrencyInput(inlinePriceForm)"
                    >
                      <el-option v-for="item in currencyOptions" :key="item.value" :label="item.label" :value="item.value" />
                    </el-select>
                    <div class="field-hint">默认按浏览器语言匹配，也可直接输入三位币种代码</div>
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :span="12">
                  <el-form-item label="厂商">
                    <el-input :model-value="getProviderName(form.provider || '')" disabled />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :span="12">
                  <el-form-item label="模型">
                    <el-input v-model="inlinePriceForm.modelName" placeholder="具体模型或 *" />
                  </el-form-item>
                </el-col>
              </el-row>
              <el-row :gutter="16">
                <el-col :xs="24" :span="8">
                  <el-form-item label="输入/1M">
                    <el-input-number
                      v-model="inlinePriceForm.inputPricePerMillion"
                      :precision="6"
                      :step="0.1"
                      :min="0"
                      controls-position="right"
                      style="width: 100%"
                    />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :span="8">
                  <el-form-item label="缓存输入/1M">
                    <el-input-number
                      v-model="inlinePriceForm.cachedInputPricePerMillion"
                      :precision="6"
                      :step="0.1"
                      :min="0"
                      controls-position="right"
                      style="width: 100%"
                    />
                  </el-form-item>
                </el-col>
                <el-col :xs="24" :span="8">
                  <el-form-item label="输出/1M">
                    <el-input-number
                      v-model="inlinePriceForm.outputPricePerMillion"
                      :precision="6"
                      :step="0.1"
                      :min="0"
                      controls-position="right"
                      style="width: 100%"
                    />
                  </el-form-item>
                </el-col>
              </el-row>
              <el-form-item label="来源 URL">
                <!-- 2026-11-11：手机上（390）这一行原来被「智能识别」按钮挤成 64px；
                     允许换行 + 输入框保底 180px，窄屏时按钮自动落到下一行 -->
                <div style="display: flex; gap: 8px; width: 100%; flex-wrap: wrap">
                  <el-input
                    v-model="inlinePriceForm.sourceUrl"
                    placeholder="主流模型可不填(自动查聚合库); 国产小厂填官方价格页 URL"
                    style="flex: 1 1 180px"
                  />
                  <el-button v-hasPermi="['smartdock:ai:edit']" type="success" plain icon="Search" :loading="priceDetecting" @click="detectPrice"
                    >智能识别</el-button
                  >
                </div>
              </el-form-item>
              <div class="official-price-actions">
                <span>{{ inlinePriceHint }}</span>
                <div>
                  <el-button plain @click="syncInlinePriceForm">重新匹配</el-button>
                  <el-button v-hasPermi="['smartdock:ai:edit']" type="primary" :loading="inlinePriceSaving" @click="saveInlinePrice"
                    >保存价格参数</el-button
                  >
                </div>
              </div>
            </div>
          </el-collapse-item>
        </el-collapse>

        <el-row :gutter="20">
          <el-col :xs="24" :span="12">
            <el-form-item label="可用性" prop="enabled">
              <el-radio-group v-model="form.enabled">
                <el-radio label="1">可用（保存即可被调用）</el-radio>
                <el-radio label="0">停用</el-radio>
              </el-radio-group>
              <div class="field-hint">
                新增时即可标为默认★（接口回退兜底）；助手对话默认在「管理 → 规则与预算 → 模型选择」设，后台 AI 沿用本页默认★回退，也可在「工作台 → 设置 → 模型设置」维护
              </div>
            </el-form-item>
          </el-col>
          <el-col :xs="24" :span="12">
            <el-form-item label="备注" prop="remark">
              <el-input v-model="form.remark" placeholder="可记录账号用途、额度或模型选择原因" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="cancel">取消</el-button>
          <el-button :loading="buttonLoading" :disabled="accessLoading" type="primary" @click="submitForm">确定</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 业务反馈批1015b Q5：钥匙编辑抽屉（原 820px 弹窗拆成「钥匙管理页签 + 本抽屉表单」；
         新增入口在页签工具栏「新增钥匙」，不再用「改为添加新钥匙」模式开关） -->
    <el-drawer v-model="keyDrawer.visible" :title="keyDrawer.title" size="480px" append-to-body class="ai-key-drawer">
      <el-alert type="info" :closable="false" show-icon class="mb-2">
        <template #title>
          {{
            accessForm.id
              ? '修改这把钥匙：留空的密钥沿用当前值，保存后立即生效于该厂商全部模型。'
              : '新增一把钥匙：与已有钥匙自动轮询分摊限流，失败/余额耗尽自动切下一把。'
          }}
        </template>
      </el-alert>
      <el-form ref="accessFormRef" :model="accessForm" :rules="accessRules" :validate-on-rule-change="false" label-width="110px">
        <el-form-item label="租户 / 厂商">
          <span>{{ tenantNameOf(String(accessForm.tenantId)) }} · {{ getProviderName(String(accessForm.provider)) }}</span>
        </el-form-item>
        <el-form-item label="钥匙标签" prop="label">
          <el-input v-model="accessForm.label" placeholder="如「主号 / 备1」，留空自动编号" style="width: 100%" />
        </el-form-item>
        <el-form-item label="Base URL" prop="baseUrl">
          <!-- 批1(2026-10-21 用户需求)：选了厂商就不该让人手填 URL——标准厂商按官方地址
               自动接入（提交时后端同口径兜底补齐）；无预置地址的厂商（自定义 / Magpie）手填 -->
          <el-input v-if="providerNeedsBaseUrl(accessForm.provider)" v-model="accessForm.baseUrl" placeholder="该厂商没有预置接口地址，必须填写 OpenAI 兼容接口地址" />
          <div v-else class="field-hint">
            {{ accessForm.baseUrl || presetBaseUrl(accessForm.provider) || '选择厂商后按官方地址自动接入' }} ·
            已按厂商官方地址自动接入，无需手填；要走中转/代理地址请选「自定义」厂商
          </div>
        </el-form-item>
        <el-form-item label="接口格式" prop="apiFormat">
          <el-select v-model="accessForm.apiFormat" style="width: 100%">
            <el-option v-for="f in apiFormats" :key="f.value" :label="f.label" :value="f.value" />
          </el-select>
          <div class="field-hint">
            该厂端点的协议类型；对话主链需 Chat Completions，其它格式仅用于连通测试
          </div>
          <div v-if="keyPathPreview" class="api-path-preview api-path-preview--drawer">
            <span class="api-path-label">实际请求</span>
            <code>{{ keyPathPreview }}</code>
          </div>
        </el-form-item>
        <el-form-item label="API Key" prop="apiKey">
          <el-input
            v-model="accessForm.apiKey"
            type="password"
            show-password
            :placeholder="accessHasKey ? '留空=沿用当前密钥' : '新增钥匙必须填写 API Key'"
          />
          <div v-if="accessHasKey" class="field-hint">当前密钥：{{ accessMaskInDialog }}</div>
        </el-form-item>
        <el-form-item label="控制台链接" prop="consoleUrl">
          <el-input v-model="accessForm.consoleUrl" placeholder="可选：厂商控制台直达链接（充值/查用量）" />
          <div v-if="accessForm.consoleUrl" class="field-hint">
            <a :href="accessForm.consoleUrl" target="_blank" rel="noopener">打开厂商控制台 ↗</a>
          </div>
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="accessForm.remark" type="textarea" :rows="2" placeholder="可选" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="keyDrawer.visible = false">取 消</el-button>
        <el-button :loading="accessSubmitting" type="primary" @click="submitAccess">保 存</el-button>
      </template>
    </el-drawer>

    <el-dialog v-model="priceDialog.visible" :title="priceDialog.title" width="760px" append-to-body>
      <el-form ref="priceFormRef" :model="priceForm" label-width="120px" class="dcs-form-narrow">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="租户编号">
              <el-input v-model="priceForm.tenantId" placeholder="000000 表示全局默认" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="厂商">
              <el-select v-model="priceForm.provider" style="width: 100%">
                <el-option v-for="item in providerOptions" :key="item.provider" :label="item.providerName" :value="item.provider" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="模型名称">
          <el-input v-model="priceForm.modelName" placeholder="可填具体模型，* 表示厂商通配" />
        </el-form-item>
        <el-row :gutter="16">
          <el-col :span="8">
            <el-form-item label="币种">
              <el-select
                v-model="priceForm.currency"
                filterable
                allow-create
                default-first-option
                clearable
                placeholder="自动匹配，可输入如 CNY/USD"
                style="width: 100%"
                @change="normalizeCurrencyInput(priceForm)"
                @blur="normalizeCurrencyInput(priceForm)"
              >
                <el-option v-for="item in currencyOptions" :key="item.value" :label="item.label" :value="item.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="输入/1M">
              <el-input-number
                v-model="priceForm.inputPricePerMillion"
                :precision="6"
                :step="0.1"
                :min="0"
                controls-position="right"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="缓存输入/1M">
              <el-input-number
                v-model="priceForm.cachedInputPricePerMillion"
                :precision="6"
                :step="0.1"
                :min="0"
                controls-position="right"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="16">
          <el-col :span="8">
            <el-form-item label="输出/1M">
              <el-input-number
                v-model="priceForm.outputPricePerMillion"
                :precision="6"
                :step="0.1"
                :min="0"
                controls-position="right"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="状态">
              <el-switch v-model="priceForm.enabled" active-value="1" inactive-value="0" active-text="启用" inactive-text="停用" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="手工覆盖">
              <el-switch v-model="priceForm.manualOverride" active-value="1" inactive-value="0" active-text="锁定" inactive-text="跟随" />
              <div class="field-hint">锁定后「从 models.dev 同步」不会覆盖本行</div>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="来源 URL">
          <el-input v-model="priceForm.sourceUrl" placeholder="官方价格页 URL" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="priceForm.remark" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="priceDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="priceSubmitting" @click="submitPriceForm">保存</el-button>
      </template>
    </el-dialog>

    <!-- Q6(2026-10-23)：JSON 导入——批量补价格（自建价目表/厂商对账表导出后直接粘贴） -->
    <el-dialog v-model="importDialog.visible" title="JSON 导入价格" width="480px" append-to-body>
      <el-alert type="info" :closable="false" show-icon class="mb-2">
        <template #title>粘贴价格数组，按 租户+厂商+模型 有则更新无则新增；标记 manualOverride=true 的行不会被 models.dev 同步覆盖。</template>
      </el-alert>
      <el-form label-width="90px">
        <el-form-item label="导入到">
          <span class="ui-pill ui-pill--muted">当前登录租户</span>
          <span class="import-foot-hint ml-2">全平台价格请用平台默认租户账号导入</span>
        </el-form-item>
        <el-form-item label="价格 JSON">
          <el-input v-model="importForm.json" type="textarea" :rows="12" :placeholder="importJsonSample" />
          <div class="field-hint">字段：provider / modelName / input / output / cachedInput（每百万 token 单价）/ currency / manualOverride</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <span class="import-foot-hint">统一按每百万 token 计价</span>
        <el-button @click="importDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="importSubmitting" @click="submitImport">导入</el-button>
      </template>
    </el-dialog>

    <!-- 额度三级管控批（Q16=1）：搜索服务编辑弹窗 -->
    <el-dialog v-model="searchEdit.visible" :title="searchEdit.id ? '编辑搜索服务' : '新增搜索服务'" width="520px" append-to-body>
      <el-alert type="info" :closable="false" show-icon class="mb-3">
        <template #title>
          账户余额由系统自动查（官方接口，单位元）；资源包次数厂商没有查询接口，填了总量之后系统每成功搜一次减一，<b>是估算</b>。
        </template>
      </el-alert>
      <el-form label-width="110px">
        <el-form-item label="搜索厂商">
          <el-select v-model="searchEdit.provider" style="width: 100%" :disabled="!!searchEdit.id">
            <el-option label="博查 Bocha" value="BOCHA" />
          </el-select>
          <div class="field-hint">将来接别家只多一行；每家的余量口径不同（金额 / 次数 / 百分比 / 查不到），不硬换算</div>
        </el-form-item>
        <el-form-item label="名称">
          <el-input v-model="searchEdit.label" maxlength="64" placeholder="留空=按厂商显示" />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input v-model="searchEdit.apiKey" type="password" show-password placeholder="sk-..." />
          <div class="field-hint">{{ searchEdit.id ? '留空 = 不改原来的 key' : '加密存储（与模型钥匙同一把钥匙）' }}</div>
        </el-form-item>
        <el-form-item label="资源包总次数">
          <el-input-number v-model="searchEdit.packTotal" :min="0" :max="100000000" style="width: 180px" placeholder="没买包就留空" />
          <div class="field-hint">厂商后台买的包总量（如体验包 1000 次）；留空 = 不估算</div>
        </el-form-item>
        <el-form-item label="资源包到期">
          <el-date-picker v-model="searchEdit.packExpireAt" type="date" value-format="YYYY-MM-DD" placeholder="选填" style="width: 180px" />
        </el-form-item>
        <el-form-item label="控制台地址">
          <el-input v-model="searchEdit.consoleUrl" placeholder="https://open.bochaai.com/" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="searchEdit.visible = false">取消</el-button>
        <el-button type="primary" :loading="searchEdit.saving" @click="onSaveSearch">保存</el-button>
      </template>
    </el-dialog>

    <!-- 2026-12-09 Q3-1：整厂删除（入口与破坏性确认框照 ZCode；影响面与默认模型守卫为本仓新增） -->
    <el-dialog
      v-model="vendorDelete.open"
      width="480px"
      class="ai-config-dialog vendor-del-dialog"
      :close-on-click-modal="false"
      append-to-body
      @opened="focusVendorDeleteCancel"
    >
      <template #header>
        <div class="vd-head"><span class="vd-warn">!</span>删除这个厂商：{{ vendorDelete.providerName }}？</div>
      </template>
      <div class="vd-body">
        <p v-if="vendorDelete.previewing" class="vd-lead">正在统计这个厂商的影响面…</p>
        <p v-else class="vd-lead">
          删除厂商「{{ vendorDelete.providerName }}」（标识：{{ vendorDelete.provider }}）在 {{ tenantOptionLabel(vendorDelete.tenantId) }} 的
          <b>{{ vendorDelete.keyCount }}</b> 把钥匙（含已停用）与
          <b>{{ vendorDelete.modelCount }}</b> 个模型配置（含已停用），删除后不可恢复。
        </p>
        <div v-if="vendorDelete.tenantOptions.length > 1" class="vd-tenant">
          <span class="vd-tenant-label">目标租户</span>
          <el-select v-model="vendorDelete.tenantId" size="small" style="width: 220px" @change="loadVendorDeletePreview()">
            <el-option v-for="t in vendorDelete.tenantOptions" :key="t" :value="t" :label="tenantOptionLabel(t)" />
          </el-select>
        </div>
        <div class="vd-impact">
          <div v-if="vendorDelete.previewing">· 正在统计影响面…</div>
          <template v-else>
            <div>· 钥匙：{{ vendorDelete.keyLabels || (vendorDelete.keyCount > 0 ? '明细暂不可见，以数量为准' : '无') }}</div>
            <div>· 模型：{{ vendorDelete.modelNames || (vendorDelete.modelCount > 0 ? '明细暂不可见，以数量为准' : '无') }}</div>
          </template>
          <div class="vd-note">名单来自当前列表与钥匙页，数量以上方预检为准。</div>
          <div class="vd-keep">· 历史会话与用量记录保留，不受影响</div>
        </div>
        <div v-if="vendorDelete.previewError" class="vd-block">影响面预检失败，暂时不能删除——请关闭后重试。</div>
        <div v-if="vendorDelete.blocked" class="vd-block">
          <div v-for="(b, i) in vendorDelete.blockers" :key="i">{{ b }}</div>
        </div>
      </div>
      <template #footer>
        <el-button ref="vendorDeleteCancelRef" @click="vendorDelete.open = false">取消</el-button>
        <el-button
          type="danger"
          plain
          :disabled="vendorDelete.blocked || vendorDelete.previewing || vendorDelete.previewError"
          :loading="vendorDelete.submitting"
          @click="confirmVendorDelete()"
          >确认删除</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<script setup name="AiConfig" lang="ts">
/**
 * AI 模型与钥匙页。
 *
 * 职责:
 * - 管理 CHAT(AI 调用) 与 EMBEDDING(向量化) 两类模型配置: 厂商/Base URL/API Key/上下文窗口/计费
 * - 一键预设(选厂商预填 Base URL+默认模型) + 在线探测(模型列表/余额/测速, 复用已保存密钥或明文)
 * - 官方 Token 计费参数维护(按 厂商+模型+租户 维度匹配, 支持文档自动识别价格)
 * - 余额批量轮询(每 30s, 业务批3-②: 401 停表/失败不降级/页面不可见暂停) + 活跃配置一键切换 + 批量健康检查 + AI 用量汇总
 *
 * 关键机制:
 * - syncInlinePriceForm 优先调 effective API 回填, 失败回退本地 priceList 按 matchPriceScore 排序匹配
 * - 编辑态 apiKey 留空表示沿用原密钥, 探测按钮走 probeSaved* 系列接口用服务端已存密钥
 * - refreshBalances 轮询失败不再降级逐卡探测(防 403 风暴); 手动「查余额」为单卡 probe(handleProbeBalance), 不经此函数
 */
import { InfoFilled, Key, Loading, Plus, QuestionFilled } from '@element-plus/icons-vue';
import { h } from 'vue';
import { isBusinessErrorCode } from '@/utils/businessError';
import ProviderLogo from './ProviderLogo.vue';
import ListState from '@/components/ListState/index.vue';
import DocDomainPanel from './DocDomainPanel.vue';
import {
  activateAiConfig,
  addAiConfig,
  delAiConfig,
  getAiConfig,
  listAiConfig,
  listAiProviderPresets,
  listAiProviderDicts,
  listAiProviderTemplates,
  listAiApiFormats,
  syncAiModelPricesFromModelsDev,
  importAiModelPrices,
  detectAiPrice,
  getAiEffectivePrice,
  upsertAiModelPrice,
  probeAiBalance,
  probeAiModels,
  probeAiSpeed,
  probeSavedAiBalance,
  probeSavedAiModels,
  probeSavedAiSpeed,
  getAiBalances,
  testAiConfig,
  updateAiConfig,
  healthCheckAiConfigs,
  getAiUsageSummary,
  listAiModelPrice,
  addAiModelPrice,
  updateAiModelPrice,
  delAiModelPrice,
  matchAiCapability,
  getAiProviderAccess,
  getAiProviderRate,
  saveAiProviderRate,
  addAiProviderAccessKey,
  updateAiProviderAccess,
  listAiProviderAccessKeys,
  changeAiKeyStatus,
  deleteAiKey,
  deleteAiProviderAccess,
  refreshAiKeyBalance,
  refreshAllAiKeyBalances,
  getAiModelHealthLatest,
  type AiModelHealthRow,
  // 额度三级管控批（Q16=1）：搜索服务
  listAiSearchServices,
  saveAiSearchService,
  changeAiSearchStatus,
  removeAiSearchService,
  refreshAiSearchBalance
} from '@/api/smartdock/ai';
import { listAllAiProviderAccessKeys } from '@/api/smartdock/ai/access';
import type { AiProvider } from '@/api/smartdock/ai';
import {
  AiBalanceVO,
  AiBalanceMap,
  AiConfigForm,
  AiConfigQuery,
  AiConfigVO,
  AiModelPriceForm,
  AiModelPriceVO,
  AiModelVO,
  AiProbeForm,
  AiProviderAccessForm,
  AiProviderAccessVO,
  AiProviderDeleteVO,
  AiProviderPresetVO,
  AiTestResultVO,
  AiApiFormatVO,
  AiProviderTemplateVO,
  AiUseType
} from '@/api/smartdock/ai/types';
import {
  buildDeleteModelsConfirm,
  buildDeleteModelsSuccessToast,
  buildVendorGroups,
  formatKeyCountSummary,
  formatKeysSummary,
  isKeyBalanceZero,
  mapInBatches,
  mergeKeyResults,
  keyBalanceHint,
  keyBalanceLabel,
  keyProbeDetail,
  keyProbeLabel,
  keyProbeState,
  probeTonePillClass,
  resolveKeyTenants,
  summarizeKeyProbes,
  dialogSectionsToOpenOnInvalid,
  vendorNavMetaText,
  vendorStatusOf,
  type KeyTenantResult,
  type VendorGroup
} from './aiConfigPure';
import { listTenant } from '@/api/system/tenant';
import { TenantVO } from '@/api/system/tenant/types';
import { tenantLabel } from '@/utils/tenantLabel';
import { currencyLabel, priceStatusMeta, priceTenantLabel } from './priceCatalog';
import { useUserStore } from '@/store/modules/user';
import { useModuleStore } from '@/store/modules/module';
import { useDeploymentStore } from '@/store/modules/deployment';
import { checkPermi } from '@/utils/permission';
import { formatFinalMultiplier } from '@/utils/modelRate';

const { proxy } = getCurrentInstance() as ComponentInternalInstance;

const loading = ref(true);
const moduleStore = useModuleStore();
const deployStore = useDeploymentStore();
// Q2：@OwnerOnly 写接口在 Solo/Shared 只认 owner（超管也不豁免）；Org 形态走角色权限。
const ownerGate = computed(() => deployStore.mode === 'org' || deployStore.vo?.owner === true);
const billingOn = computed(() => moduleStore.loaded && moduleStore.isEnabled('billing'));
const loadError = ref(false);
const buttonLoading = ref(false);
const togglingId = ref<number | string | null>(null);
const showSearch = ref(true);
const total = ref(0);
const ids = ref<Array<string | number>>([]);
const configList = ref<AiConfigVO[]>([]);
const providerOptions = ref<AiProviderPresetVO[]>([]);
const providerDictOptions = ref<any[]>([]);
/** Q5(2026-10-23)：厂商模板（2026-12-09 加 Magpie 后 21 条）+ 接口格式字典（3 种），模板选中即带出地址/格式/模型 */
const providerTemplates = ref<AiProviderTemplateVO[]>([]);
const apiFormats = ref<AiApiFormatVO[]>([]);
const selectedTemplateId = ref('');
const priceDetecting = ref(false);
const modelOptions = ref<AiModelVO[]>([]);
/** 业务批4 Q16-A：免费/付费两组派生视图（free=null 的厂商如实留在付费组，不标徽章） */
const freeModelOptions = computed(() => modelOptions.value.filter((o) => o.free === true));
const paidModelOptions = computed(() => modelOptions.value.filter((o) => o.free !== true));
const priceList = ref<AiModelPriceVO[]>([]);
const tenantOptions = ref<TenantVO[]>([]);
const tenantLoading = ref(false);
const priceLoading = ref(false);
const priceTotal = ref(0);
const balanceInfo = ref<AiBalanceVO>();
const speedInfo = ref<AiTestResultVO>();
const balanceResults = ref<AiBalanceMap>({});
let balanceTimer: ReturnType<typeof setInterval> | undefined;
// AI 用量统计
const usageSummary = ref<any>(null);
/** 用量汇总取不到时不能显示成 0 次调用——那等于告诉用户「没人用过」 */
const usageError = ref(false);
const headerMetrics = computed(() => [
  { label: '配置总数', value: total.value, hint: '当前筛选范围内的模型配置', tone: 'primary' as const },
  { label: '已启用', value: configList.value.filter((item) => item.enabled === '1').length, hint: '当前页可参与业务调用', tone: 'success' as const },
  {
    label: '模型厂商',
    value: new Set(configList.value.map((item) => item.provider).filter(Boolean)).size,
    hint: '当前页覆盖的供应商',
    tone: 'neutral' as const
  },
  {
    label: '累计调用',
    value: usageError.value ? '—' : usageSummary.value?.totalCalls || 0,
    hint: usageError.value ? '用量汇总暂时取不到' : '来自 AI 用量汇总',
    tone: 'warning' as const
  }
]);
const goUsageDetail = () => proxy.$router.push('/tenant/ai-usage');
// 加载 AI 用量汇总(累计调用次数等), 用于头部指标卡; 失败标记成「取不到」, 不影响列表加载
const loadUsageSummary = async () => {
  try {
    const res: any = await getAiUsageSummary();
    usageSummary.value = res.data || null;
    usageError.value = false;
  } catch {
    usageSummary.value = null;
    usageError.value = true;
  }
};
const probeLoading = reactive({
  models: false,
  balance: false,
  speed: false
});

const queryFormRef = ref<ElFormInstance>();
const configFormRef = ref<ElFormInstance>();

const dialog = reactive<DialogOption>({
  visible: false,
  title: ''
});
const priceDialog = reactive<DialogOption>({
  visible: false,
  title: ''
});
const priceSubmitting = ref(false);

// ===== 批B 多模型改造：厂商接入（钥匙单一真源，一厂一行一处改全厂生效）=====
/** 模型弹窗当前 (租户,厂商) 的接入状态；null=未接入（表单切「首次配置需填 Key」形态） */
const accessInfo = ref<AiProviderAccessVO | null>(null);
const accessFormRef = ref<ElFormInstance>();
const accessDialog = reactive<DialogOption>({ visible: false, title: '' }); // 旧弹窗残座（模板已撤）
/** 业务反馈批1015b Q5：钥匙编辑抽屉（替代旧 820px 弹窗的表单区） */
const keyDrawer = reactive<DialogOption>({ visible: false, title: '' });
/** 钥匙管理页签：当前查看的 厂商×租户（Q6：租户可切，角标与列表口径不再打架） */
const keysProvider = ref<AiProvider | ''>('');
const keysTenantId = ref('');
/** 钥匙管理口径对齐（2026-10-16）：厂商组跨租户时默认「全部租户」聚合视图——列表行数=入口角标把数，
 *  根治"角标 2 把、钥匙管理只有 1 把"（第二把在其他租户名下，原来藏在租户下拉里） */
const KEYS_ALL_TENANTS = '__ALL__';
const myTenantId = computed(() => useUserStore().tenantId || '');
/** 工作台入口权限：没有工作台权限的账号只留文字提示，不给死链 */
const canEnterWorkbench = computed(() => checkPermi(['agentws:workspace:use']));
/** 定价中心入口权限：只有平台管理员能进；没权限只给文字提示，不给死链 */
const canManagePricing = computed(() => checkPermi(['smartdock:pricing:manage']));
const tenantNameOf = (tid: string) => {
  const hit = tenantOptions.value.find((t) => t.tenantId === tid);
  return hit ? hit.companyName || hit.contactUserName || tid : tid;
};
const keysEmptyText = computed(() =>
  keysTenantId.value === KEYS_ALL_TENANTS
    ? '该厂商各租户都还没有钥匙，点右上「新增钥匙」配置第一把'
    : '该租户在此厂商还没有钥匙，点右上「新增钥匙」配置第一把'
);
const keysLoading = ref(false);
const accessSubmitting = ref(false);
/** 弹窗自己的掩码快照（k3 P1：不再借用模型表单的 accessInfo——从列表打开别租户/别厂时掩码会错位） */
const accessMaskInDialog = ref('');
const accessHasKey = computed(() => !!accessMaskInDialog.value);
const initAccessFormData: AiProviderAccessForm = {
  tenantId: '',
  provider: '',
  baseUrl: '',
  apiKey: '',
  apiFormat: 'CHAT_COMPLETIONS',
  consoleUrl: '',
  remark: ''
};
const accessForm = ref<AiProviderAccessForm>({ ...initAccessFormData });
/** 首建必须填 Key；已有接入留空沿用（占位符/校验与后端 upsert 口径一致）；
 *  批1：标准厂商地址自动接入，Base URL 仅「自定义」厂商必填 */
const accessRules = computed(() => ({
  baseUrl: providerNeedsBaseUrl(accessForm.value.provider)
    ? [{ required: true, message: '该厂商没有预置接口地址，必须填写接口地址', trigger: 'blur' }]
    : [],
  apiKey: accessHasKey.value ? [] : [{ required: true, message: '首次配置接入必须填写 API Key', trigger: 'blur' }]
}));
/** 批1：厂商官方默认地址（providerOptions 即 presets 接口下发） */
const presetBaseUrl = (provider: string) => providerOptions.value.find((item) => item.provider === provider)?.baseUrl || '';
/** 没有预置地址的厂商（自定义 / Magpie 本地网关）必须手填 Base URL */
const providerNeedsBaseUrl = (provider: string) => provider === 'CUSTOM' || !presetBaseUrl(provider);
/** 接入状态请求定序令牌：租户/厂商快速切换时丢弃过期响应，防晚到的旧响应覆盖新形态 */
let accessReqSeq = 0;
/** 接入状态加载中（表单保存按钮防抖：未拉到状态就保存会走错分支） */
const accessLoading = ref(false);
/** 租户/厂商变化时拉接入状态：已接入→表单钥匙区改「由厂商接入提供」并回填 baseUrl */
const loadAccessState = async () => {
  const tenantId = String(form.value.tenantId || '');
  const provider = String(form.value.provider || '');
  if (!tenantId || !provider) {
    accessReqSeq++;
    accessInfo.value = null;
    accessLoading.value = false;
    return;
  }
  const seq = ++accessReqSeq;
  accessLoading.value = true;
  try {
    const res: any = await getAiProviderAccess({ tenantId, provider });
    if (seq !== accessReqSeq) {
      return;
    }
    const vo = (res?.data ?? null) as AiProviderAccessVO | null;
    accessInfo.value = vo;
    if (vo) {
      // 已接入→钥匙归接入层管：表单里任何残留明文都不得提交——防"先填 key 再选租户"
      // 把残留值覆盖成接入层好钥匙（upsert 真钥匙即整厂换钥）。掩码态下表单值无意义
      form.value.apiKey = '';
      if (vo.baseUrl) {
        // 表单 baseUrl 展示接入层值（提交时后端忽略行内列），探测也按它走
        form.value.baseUrl = vo.baseUrl;
      }
    }
  } catch {
    if (seq !== accessReqSeq) {
      return;
    }
    // 拉不到按未接入展示（保存时后端守卫兜底），不阻断表单
    accessInfo.value = null;
  } finally {
    if (seq === accessReqSeq) {
      accessLoading.value = false;
    }
  }
};
// ===== AI 缺口批 Q8（2026-10-14）：钥匙池状态 =====
/** 钥匙列表（掩码+启停+主钥匙标记+余额快照） */
const keyList = ref<AiProviderAccessVO[]>([]);
/** 钥匙列表取不到 ≠ 没有钥匙：失败时摘要与空态都走「暂时取不到」，不许写成「共 0 把」 */
const keysError = ref(false);
const balanceRefreshingId = ref<number | string | null>(null);
/** Q8 补遗：表单处于「添加新钥匙」形态（无 id 也可能是编辑主钥匙的批B 兼容态，靠它区分） */
const accessAddMode = ref(false);
const balanceRefreshingAll = ref(false);

/** Q6/Q3-1：该厂商的租户清单（模型行租户 ∪ 钥匙行租户，0 模型有钥匙的厂商也能筛） */
const keysTenantOptions = computed<TenantVO[]>(() => {
  const provider = String(keysProvider.value || '');
  if (!provider) {
    return [];
  }
  const ids = new Set<string>();
  for (const [tid, rows] of Object.entries(tenantAccessRows.value)) {
    if ((rows || []).some((r) => String(r.provider) === provider)) {
      ids.add(String(tid));
    }
  }
  const g = vendorGroups.value.find((x) => x.provider === provider);
  if (g) {
    g.tenants.forEach((tid) => ids.add(String(tid)));
  }
  return [...ids].filter(Boolean).map((id) => {
    const hit = tenantOptions.value.find((t) => t.tenantId === id);
    return hit ?? ({ tenantId: id, companyName: '', contactUserName: '' } as TenantVO);
  });
});
/** Q5：池摘要行——几把/几启用/主钥匙是谁/探测健康度（与模型页只读摘要同一口径） */
const keysSummary = computed(() =>
  formatKeysSummary(keyList.value, {
    error: keysError.value,
    allTenantsScope: keysTenantId.value === KEYS_ALL_TENANTS
  })
);

/* ===== 额度三级管控批（Q16=1）：搜索服务小节 =====
   两套余量口径分开显示：余额（元，官方接口自动查）/ 资源包（次数，估算）。
   查不到就显示「查不到」或「—」，绝不把次数换算成金额硬比（板上点名的坑②）。 */
interface SearchRow {
  id: number;
  tenantId: string;
  provider: string;
  label?: string;
  enabled: string;
  apiKeyMask?: string | null;
  hasKey: boolean;
  consoleUrl?: string;
  balanceAmount?: number | null;
  balanceCurrency?: string | null;
  balanceCheckedAt?: string | null;
  balanceStatus?: string | null;
  packTotal?: number | null;
  packUsed?: number | null;
  packExpireAt?: string | null;
}
const searchRows = ref<SearchRow[]>([]);
const searchLoading = ref(false);
const searchRefreshingId = ref<number | null>(null);
const searchEdit = reactive({
  visible: false,
  saving: false,
  id: 0,
  provider: 'BOCHA',
  label: '',
  apiKey: '',
  consoleUrl: '',
  packTotal: undefined as number | undefined,
  packExpireAt: ''
});
const providerNameOfSearch = (p: string) => (p === 'BOCHA' ? '博查 Bocha' : p);
/** 资源包剩余（估算）：总量 - 系统累计调用；算不出返回「—」 */
/**
 * 多把钥匙 Q3=1：这把会不会被系统跳过？
 * 与后端 SearchKeyPool.isFreshZeroBalance 同口径——余额查到是 0、且 24 小时内查过，选路时跳过。
 * 老快照不据此跳过（防误伤），所以这里也要判时间窗，不能只看 amount=0。
 */
const isSearchKeySkipped = (row: SearchRow): boolean => {
  if (row.enabled === '0') return false; // 停用单独显示
  if (row.balanceStatus !== 'OK' || row.balanceAmount == null) return false;
  if (Number(row.balanceAmount) > 0) return false;
  const checked = row.balanceCheckedAt ? Date.parse(String(row.balanceCheckedAt).replace(' ', 'T')) : NaN;
  if (Number.isNaN(checked)) return false; // 没有查询时间就当老快照，不跳过
  return Date.now() - checked <= 24 * 60 * 60 * 1000;
};
const packLeftText = (row: SearchRow): string => {
  if (row.packTotal == null) return '—';
  const used = row.packUsed ?? 0;
  const left = Math.max(0, row.packTotal - used);
  return `${fmtNumSmall(left)}/${fmtNumSmall(row.packTotal)}`;
};
const fmtNumSmall = (n: number) => n.toLocaleString('zh-CN');

const loadSearchRows = async () => {
  searchLoading.value = true;
  try {
    const res: any = await listAiSearchServices();
    searchRows.value = (res?.data ?? []) as SearchRow[];
  } catch {
    searchRows.value = [];
  } finally {
    searchLoading.value = false;
  }
};
const openSearchEdit = (row?: SearchRow) => {
  searchEdit.visible = true;
  searchEdit.id = row?.id ?? 0;
  searchEdit.provider = row?.provider ?? 'BOCHA';
  searchEdit.label = row?.label ?? '';
  // 编辑时不回填 key（后端只回掩码）——留空 = 不改
  searchEdit.apiKey = '';
  searchEdit.consoleUrl = row?.consoleUrl ?? 'https://open.bochaai.com/';
  searchEdit.packTotal = row?.packTotal ?? undefined;
  searchEdit.packExpireAt = row?.packExpireAt ?? '';
};
const onSaveSearch = async () => {
  searchEdit.saving = true;
  try {
    await saveAiSearchService({
      id: searchEdit.id || undefined,
      provider: searchEdit.provider,
      label: searchEdit.label || undefined,
      apiKey: searchEdit.apiKey || undefined,
      consoleUrl: searchEdit.consoleUrl || undefined,
      packTotal: searchEdit.packTotal ?? null,
      packExpireAt: searchEdit.packExpireAt || null
    });
    proxy?.$modal.msgSuccess('已保存');
    searchEdit.visible = false;
    await loadSearchRows();
  } catch (e: any) {
    proxy?.$modal.msgError(e?.msg || '保存失败');
  } finally {
    searchEdit.saving = false;
  }
};
const onToggleSearch = async (row: SearchRow) => {
  try {
    await changeAiSearchStatus(row.id, row.enabled === '0' ? '1' : '0');
    await loadSearchRows();
  } catch {
    proxy?.$modal.msgError('操作失败');
  }
};
const focusDangerCancel = () => {
  nextTick(() => {
    setTimeout(() => {
      document.querySelector<HTMLButtonElement>('.el-message-box .ai-confirm-cancel')?.focus();
    }, 0);
  });
};
/** Q4：删除确认默认焦点落「取消」、确认按钮红字红边，防回车误删 */
const confirmDanger = async (message: any, title = '系统提示') => {
  const pending = ElMessageBox.confirm(message, title, {
    type: 'warning',
    confirmButtonText: '确认删除',
    cancelButtonText: '取消',
    confirmButtonType: 'danger',
    confirmButtonClass: 'ai-confirm-danger is-plain',
    cancelButtonClass: 'ai-confirm-cancel',
    autofocus: false
  });
  focusDangerCancel();
  await pending;
};
const onRemoveSearch = async (row: SearchRow) => {
  try {
    await confirmDanger(`删除搜索服务「${row.label || providerNameOfSearch(row.provider)}」？联网搜索会回落到系统参数里的 key（如果有）。`);
  } catch {
    return;
  }
  try {
    await removeAiSearchService(row.id);
    proxy?.$modal.msgSuccess('已删除');
    await loadSearchRows();
  } catch {
    proxy?.$modal.msgError('删除失败');
  }
};
const onRefreshSearch = async (row: SearchRow) => {
  searchRefreshingId.value = row.id;
  try {
    const res: any = await refreshAiSearchBalance(row.id);
    const d = res?.data ?? {};
    if (d.status === 'OK') {
      proxy?.$modal.msgSuccess(`余额 ￥${Number(d.balanceAmount ?? 0).toFixed(2)}`);
    } else {
      // 查不到就说查不到——不许显示 0（那是「没钱」），也不许拿旧值冒充新值
      proxy?.$modal.msgWarning(d.message || '查不到余额');
    }
    await loadSearchRows();
  } catch {
    proxy?.$modal.msgError('查询失败');
  } finally {
    searchRefreshingId.value = null;
  }
};

/** 载入钥匙列表并让表单对齐主钥匙（无行=首配形态） */
const loadKeyList = async (tenantId: string, provider: string) => {  keysLoading.value = true;
  try {
    const res: any = await listAiProviderAccessKeys({ tenantId, provider });
    keyList.value = (res?.data ?? []) as AiProviderAccessVO[];
    keysError.value = false;
  } catch {
    keyList.value = [];
    keysError.value = true;
  } finally {
    keysLoading.value = false;
  }
};

/** 表单对齐某把钥匙（编辑形态） */
const onEditKey = (row: AiProviderAccessVO) => {
  accessAddMode.value = false;
  accessForm.value = {
    id: row.id,
    tenantId: row.tenantId,
    provider: row.provider,
    baseUrl: row.baseUrl || '',
    apiKey: '',
    apiFormat: row.apiFormat || 'CHAT_COMPLETIONS',
    consoleUrl: row.consoleUrl || '',
    remark: row.remark || '',
    label: row.label || ''
  };
  accessMaskInDialog.value = row.apiKeyMask || '';
  keyDrawer.title = `编辑钥匙 · ${row.label || row.apiKeyMask || '未命名'}`;
  keyDrawer.visible = true;
};

/** 表单切回新增形态（保留租户/厂商；同厂沿用 Base URL——多把钥匙通常同端点）。
 *  Q8 补遗：置 addMode——无 id 走 POST /access/add
 *  真新增（PUT /access 的无 id=编辑主钥匙是批B 兼容语义，「添加新钥匙」原来永远编辑首行） */
const onAddKeyForm = (tenantId?: string, provider?: string) => {
  accessAddMode.value = true;
  const nextProvider = (provider ?? keysProvider.value ?? accessForm.value.provider ?? '') as AiProvider;
  // 全部租户模式下没有具体租户上下文，新增默认落本租户（要给其他租户加钥匙先在租户下拉切过去）
  const ctxTenant = keysTenantId.value === KEYS_ALL_TENANTS ? myTenantId.value || keysTenantOptions.value[0]?.tenantId || '' : keysTenantId.value;
  const nextTenant = String(tenantId ?? ctxTenant ?? accessForm.value.tenantId ?? '');
  const keepBaseUrl = accessForm.value.provider === nextProvider ? accessForm.value.baseUrl : '';
  accessForm.value = {
    ...initAccessFormData,
    tenantId: nextTenant,
    provider: nextProvider,
    baseUrl: keepBaseUrl || (nextProvider !== 'CUSTOM' ? presetBaseUrl(nextProvider) : ''),
    apiFormat: accessForm.value.provider === nextProvider ? accessForm.value.apiFormat || 'CHAT_COMPLETIONS' : 'CHAT_COMPLETIONS'
  };
  accessMaskInDialog.value = '';
  keyDrawer.title = `新增钥匙 · ${nextProvider ? getProviderName(nextProvider) : ''}（${nextTenant || '未选租户'}）`;
  keyDrawer.visible = true;
  void nextTick(() => accessFormRef.value?.clearValidate());
};

/** 打开「管理钥匙」弹窗：row 优先（厂商中心/列表组头），否则用模型表单当前租户/厂商 */
const openAccessDialog = async (row?: AiConfigVO) => {
  const tenantId = String(row?.tenantId ?? form.value.tenantId ?? '');
  const provider = String(row?.provider ?? form.value.provider ?? '');
  if (!tenantId || !provider || provider === 'undefined') {
    proxy?.$modal.msgWarning('请先选择租户和厂商');
    return;
  }
  // 业务反馈批1015b Q5：入口改为跳「钥匙管理」页签并自动定位该 厂商×租户（不再开弹窗）
  keysProvider.value = provider as AiProvider;
  keysTenantId.value = tenantId;
  activeTab.value = 'keys';
  await reloadKeysView();
};

/** 页签：厂商切换 → 租户下拉换成该厂有配置的租户；多租户默认「全部租户」（与角标同口径），单租户落"我的租户" */
const onKeysProviderChange = async () => {
  const tenants = keysTenantOptions.value.map((t) => String(t.tenantId));
  keysTenantId.value = tenants.length > 1 ? KEYS_ALL_TENANTS : tenants.includes(String(myTenantId.value)) ? String(myTenantId.value) : (tenants[0] ?? '');
  await onKeysFilterChange();
};
/** 页签：厂商/租户任一变化 → 重拉钥匙列表（按当前筛选模式） */
const onKeysFilterChange = async () => {
  await reloadKeysView();
};
/** 按当前筛选重载钥匙列表：「全部租户」= 扁平该厂商全部租户的钥匙（本租户行排前）；单租户走原单对加载 */
const reloadKeysView = async () => {
  if (!keysProvider.value) {
    keyList.value = [];
    return;
  }
  if (keysTenantId.value === KEYS_ALL_TENANTS) {
    const tenants = keysTenantOptions.value.map((t) => String(t.tenantId)).filter(Boolean);
    keysLoading.value = true;
    let failed = 0;
    try {
      const lists = await Promise.all(
        tenants.map(async (tid) => {
          try {
            const res: any = await listAiProviderAccessKeys({ tenantId: tid, provider: String(keysProvider.value) });
            return (res?.data ?? []) as AiProviderAccessVO[];
          } catch {
            failed += 1;
            return [] as AiProviderAccessVO[];
          }
        })
      );
      const mine = myTenantId.value;
      keyList.value = lists.flat().sort((a, b) => (String(a.tenantId) === mine ? -1 : String(b.tenantId) === mine ? 1 : 0));
      // 任一租户失败都算不完整：列表里少的那几把钥匙会让人误删/误加
      keysError.value = failed > 0;
    } finally {
      keysLoading.value = false;
    }
    return;
  }
  if (keysTenantId.value) {
    await loadKeyList(keysTenantId.value, String(keysProvider.value));
  } else {
    keyList.value = [];
  }
};

/** 同厂商同租户的全部钥匙行（厂商组并集 ∪ 当前页签列表，按 id 去重） */
const sameVendorKeyRows = (row: AiProviderAccessVO) => {
  const g = vendorGroups.value.find((x) => x.provider === row.provider);
  const seen = new Set<string | number>();
  const rows: AiProviderAccessVO[] = [];
  for (const k of [...(g?.keyRows ?? []), ...keyList.value]) {
    if (k.provider !== row.provider || String(k.tenantId) !== String(row.tenantId)) continue;
    const key = k.id ?? `${k.tenantId}-${k.apiKeyMask}-${k.label}`;
    if (seen.has(key)) continue;
    seen.add(key);
    rows.push(k);
  }
  return rows;
};
/** 最后一把启用中的钥匙不能停用/删除；悬停与禁用都走这把尺 */
const isLastEnabledKey = (row: AiProviderAccessVO) => {
  if (row.enabled === '0') return false;
  const enabled = sameVendorKeyRows(row).filter((k) => k.enabled !== '0');
  return enabled.length <= 1;
};
const lastKeyTip = (row: AiProviderAccessVO) => (isLastEnabledKey(row) ? '最后一把启用中的钥匙不能删除或停用' : '');

/** 钥匙启停（不能停最后一把启用中的——后端 409 人话兜底） */
const onToggleKey = async (row: AiProviderAccessVO) => {
  if (isLastEnabledKey(row)) {
    proxy?.$modal.msgWarning('最后一把启用中的钥匙不能删除或停用');
    return;
  }
  const next = row.enabled === '0' ? '1' : '0';
  try {
    await changeAiKeyStatus(row.id!, next as '0' | '1');
    proxy?.$modal.msgSuccess(next === '1' ? '已启用，重新参与轮询' : '已停用（保留余额快照，可随时再启用）');
    await reloadKeysView();
    void refreshKeyBadge(String(row.tenantId), String(row.provider));
  } catch {
    /* 409/错误已统一弹错；列表不翻动 */
  }
};

/** 删除钥匙（软删，不能删最后一把启用中的） */
const onDeleteKey = async (row: AiProviderAccessVO) => {
  if (isLastEnabledKey(row)) {
    proxy?.$modal.msgWarning('最后一把启用中的钥匙不能删除或停用');
    return;
  }
  try {
    await confirmDanger(`确认删除钥匙「${row.label || row.apiKeyMask}」？该厂模型将不再使用它调用。`);
  } catch {
    return;
  }
  try {
    await deleteAiKey(row.id!);
    proxy?.$modal.msgSuccess('钥匙已删除');
    await reloadKeysView();
    await getList();
  } catch {
    /* 409/错误已统一弹错 */
  }
};

/** 单钥匙余额刷新（实查厂商端点落快照）。失败也要重载：后端已把 FAILED 快照落库，不刷会一直显示旧文案 */
const onRefreshKeyBalance = async (row: AiProviderAccessVO) => {
  balanceRefreshingId.value = row.id!;
  try {
    await refreshAiKeyBalance(row.id!);
  } catch {
    /* 失败已统一弹错（快照保留旧值） */
  } finally {
    await reloadKeysView();
    void refreshKeyBadge(String(row.tenantId), String(row.provider));
    balanceRefreshingId.value = null;
  }
};

/** 整厂余额批量刷新 */
const onRefreshAllBalances = async () => {
  // 业务反馈批1015b Q5：批量刷新作用于页签当前查看的 厂商×租户；全部租户模式=逐租户并刷（2026-10-16 口径对齐）
  const provider = String(keysProvider.value || accessForm.value.provider || '');
  if (!provider) return;
  const targets =
    keysTenantId.value === KEYS_ALL_TENANTS
      ? [...new Set(keyList.value.map((k) => String(k.tenantId)).filter(Boolean))]
      : [String(keysTenantId.value || accessForm.value.tenantId || '')];
  if (!targets[0]) return;
  balanceRefreshingAll.value = true;
  try {
    await Promise.all(targets.map((t) => refreshAllAiKeyBalances({ tenantId: t, provider }).catch(() => undefined)));
  } catch {
    /* 失败已统一弹错（部分钥匙的快照仍已落库） */
  } finally {
    await reloadKeysView();
    targets.forEach((t) => void refreshKeyBadge(t, provider));
    balanceRefreshingAll.value = false;
  }
};

const submitAccess = async () => {
  // 批1：标准厂商地址自动接入（后端同口径兜底，这里先补齐让探测/校验链路都拿到值）
  // N1 回修（dspro P1-4）：只补空值——模板选过国际站（api.z.ai / api.moonshot.cn /
  // dashscope-intl / api.minimax.io / api.siliconflow.com）时不能再被国内预置地址覆盖
  if (accessForm.value.provider !== 'CUSTOM' && !accessForm.value.baseUrl) {
    const preset = presetBaseUrl(accessForm.value.provider);
    if (preset) accessForm.value.baseUrl = preset;
  }
  await accessFormRef.value?.validate();
  accessSubmitting.value = true;
  try {
    // Q8 补遗：新增形态走 /access/add 真插入（首配建首行等价）；编辑形态沿用 PUT
    const res: any = accessAddMode.value ? await addAiProviderAccessKey(accessForm.value) : await updateAiProviderAccess(accessForm.value);
    const n = res?.data?.affectedModelCount;
    proxy?.$modal.msgSuccess(n != null ? `已保存，新钥匙立即生效于该厂商的 ${n} 个模型` : '钥匙已保存');
    // Q8：弹窗保持打开刷新钥匙列表；模型弹窗开着同厂 → 刷新接入状态；列表刷新✓标记
    const added = accessAddMode.value ? (res?.data as AiProviderAccessVO | undefined) : undefined;
    await reloadKeysView();
    // Q5：保存成功收抽屉回列表（新增行落进表格自然可见；连续再加点工具栏「新增钥匙」）
    keyDrawer.visible = false;
    if (dialog.visible) {
      void loadAccessState();
    }
    await getList();
  } catch {
    /* request.ts 已统一弹错 */
  } finally {
    accessSubmitting.value = false;
  }
};

const currencyOptions = [
  { label: 'CNY - 人民币', value: 'CNY' },
  { label: 'USD - 美元', value: 'USD' },
  { label: 'HKD - 港币', value: 'HKD' },
  { label: 'TWD - 新台币', value: 'TWD' },
  { label: 'EUR - 欧元', value: 'EUR' },
  { label: 'JPY - 日元', value: 'JPY' },
  { label: 'KRW - 韩元', value: 'KRW' },
  { label: 'GBP - 英镑', value: 'GBP' },
  { label: 'SGD - 新加坡元', value: 'SGD' },
  { label: 'AUD - 澳元', value: 'AUD' },
  { label: 'CAD - 加元', value: 'CAD' }
];

const regionCurrencyMap: Record<string, string> = {
  CN: 'CNY',
  HK: 'HKD',
  MO: 'MOP',
  TW: 'TWD',
  US: 'USD',
  GB: 'GBP',
  EU: 'EUR',
  FR: 'EUR',
  DE: 'EUR',
  IT: 'EUR',
  ES: 'EUR',
  NL: 'EUR',
  IE: 'EUR',
  JP: 'JPY',
  KR: 'KRW',
  SG: 'SGD',
  AU: 'AUD',
  CA: 'CAD',
  NZ: 'NZD',
  MY: 'MYR',
  TH: 'THB',
  IN: 'INR',
  ID: 'IDR',
  PH: 'PHP',
  VN: 'VND'
};

const languageCurrencyMap: Record<string, string> = {
  zh: 'CNY',
  en: 'USD',
  ja: 'JPY',
  ko: 'KRW'
};

const normalizeCurrency = (value?: string) =>
  String(value || '')
    .trim()
    .toUpperCase();

const getBrowserCurrency = () => {
  if (typeof navigator === 'undefined') return 'CNY';
  const locales = Array.from(new Set([navigator.language, ...(navigator.languages || [])].filter(Boolean)));
  for (const locale of locales) {
    const parts = locale.replace('_', '-').split('-').filter(Boolean);
    const language = parts[0]?.toLowerCase();
    const region = parts
      .slice(1)
      .reverse()
      .find((part) => /^[A-Za-z]{2}$/.test(part))
      ?.toUpperCase();
    if (region && regionCurrencyMap[region]) return regionCurrencyMap[region];
    if (language && languageCurrencyMap[language]) return languageCurrencyMap[language];
  }
  return 'CNY';
};

const normalizeCurrencyInput = (target: AiModelPriceForm) => {
  target.currency = normalizeCurrency(target.currency) || getBrowserCurrency();
};

const initPriceFormData: AiModelPriceForm = {
  tenantId: '000000',
  provider: undefined,
  modelName: '',
  currency: getBrowserCurrency(),
  inputPricePerMillion: 0,
  cachedInputPricePerMillion: 0,
  outputPricePerMillion: 0,
  enabled: '1',
  sourceUrl: '',
  manualOverride: '1',
  remark: ''
};

const initFormData: AiConfigForm = {
  configId: undefined,
  tenantId: '',
  provider: undefined,
  useType: 'CHAT',
  baseUrl: '',
  apiKey: '',
  apiFormat: 'CHAT_COMPLETIONS',
  modelName: '',
  contextWindow: 128000,
  maxTokens: undefined,
  temperature: 0.2,
  timeoutSeconds: 60,
  enabled: '1',
  unitPricePerCall: 0.01,
  balanceQueryEnabled: '1',
  billingMode: 'OFFICIAL_TOKEN',
  serviceFeeRate: 0,
  creditMultiplier: undefined as number | undefined,
  creditPricingMode: '',
  creditInputPerMillion: undefined as number | null | undefined,
  creditCachedInputPerMillion: undefined as number | null | undefined,
  creditOutputPerMillion: undefined as number | null | undefined,
  creditPerCall: undefined as number | null | undefined,
  reasoningEffort: '',
  remark: ''
};

const data = reactive<PageData<AiConfigForm, AiConfigQuery>>({
  form: { ...initFormData },
  queryParams: {
    pageNum: 1,
    // R1 厂商中心：全量拉取按厂商分组渲染（真实数据量=每租户几家厂商×几条模型，远小于 500）
    pageSize: 500,
    tenantId: undefined,
    provider: undefined,
    useType: undefined,
    enabled: undefined
  },
  rules: {
    tenantId: [{ required: true, message: '租户编号不能为空', trigger: 'change' }],
    provider: [{ required: true, message: '模型厂商不能为空', trigger: 'change' }],
    baseUrl: [{ required: true, message: 'Base URL不能为空', trigger: 'blur' }],
    apiKey: [
      {
        validator: (_rule: any, value: string, callback: (error?: Error) => void) => {
          // 批B: 已有厂商接入 → 钥匙由接入层管, 表单免填; 未接入时首次配置必填
          if (accessInfo.value) {
            callback();
            return;
          }
          if (!form.value.configId && !value) {
            callback(new Error('API Key不能为空（该厂商首次配置）'));
            return;
          }
          callback();
        },
        trigger: 'blur'
      }
    ],
    modelName: [{ required: true, message: '模型名称不能为空', trigger: 'change' }],
    contextWindow: [{ required: true, message: '上下文窗口不能为空', trigger: 'blur' }],
    enabled: [{ required: true, message: '状态不能为空', trigger: 'change' }]
  }
});

const { queryParams, form, rules } = toRefs(data);

/* ===== 2026-12-26 拍板 Q2-1：筛选收成「搜索模型… + 筛选」两个控件 ===== */
const modelSearch = ref('');
const filterPopoverRef = ref();
const filterDraft = reactive({
  tenantId: '',
  provider: '',
  useType: '' as AiUseType | '',
  enabled: '' as '0' | '1' | ''
});
const activeFilterCount = computed(
  () =>
    [queryParams.value.tenantId, queryParams.value.provider, queryParams.value.useType, queryParams.value.enabled].filter(
      (v) => v !== undefined && v !== null && v !== ''
    ).length
);
const filterSummaryText = computed(() => {
  const parts: string[] = [];
  if (queryParams.value.tenantId) parts.push(`租户 ${queryParams.value.tenantId}`);
  if (queryParams.value.provider) parts.push(getProviderName(String(queryParams.value.provider)));
  if (queryParams.value.useType) parts.push(useTypeLabel(String(queryParams.value.useType)));
  if (queryParams.value.enabled) parts.push(queryParams.value.enabled === '1' ? '可用' : '停用');
  return parts.join(' · ');
});
const syncFilterDraftFromQuery = () => {
  filterDraft.tenantId = String(queryParams.value.tenantId || '');
  filterDraft.provider = String(queryParams.value.provider || '');
  filterDraft.useType = (queryParams.value.useType || '') as AiUseType | '';
  filterDraft.enabled = (queryParams.value.enabled || '') as '0' | '1' | '';
};
const applyModelFilters = () => {
  queryParams.value.tenantId = filterDraft.tenantId.trim() || undefined;
  queryParams.value.provider = filterDraft.provider || undefined;
  queryParams.value.useType = filterDraft.useType || undefined;
  queryParams.value.enabled = filterDraft.enabled || undefined;
  queryParams.value.pageNum = 1;
  filterPopoverRef.value?.hide?.();
  void getList();
};
const clearModelFilters = () => {
  filterDraft.tenantId = '';
  filterDraft.provider = '';
  filterDraft.useType = '';
  filterDraft.enabled = '';
  queryParams.value.tenantId = undefined;
  queryParams.value.provider = undefined;
  queryParams.value.useType = undefined;
  queryParams.value.enabled = undefined;
  queryParams.value.pageNum = 1;
  filterPopoverRef.value?.hide?.();
  void getList();
};
/** E2E-1（TDZ P0）：watch 必须在 toRefs 解构出 form 之后注册——侦听源 getter 在 setup 同步求值，
 *  放在解构前会「Cannot access 'form' before initialization」页面首开即白屏（批B-3 埋雷，E2E 首开抓获） */
watch(
  [() => form.value.tenantId, () => form.value.provider],
  () => {
    void loadAccessState();
  },
  { flush: 'post' }
);
const priceForm = ref<AiModelPriceForm>({ ...initPriceFormData });
const inlinePriceForm = ref<AiModelPriceForm>({ ...initPriceFormData });
const inlinePriceSaving = ref(false);
const priceQuery = reactive({
  pageNum: 1,
  pageSize: 100
});
const priceFormRef = ref<ElFormInstance>();

const getProviderName = (provider: string) => providerOptions.value.find((item) => item.provider === provider)?.providerName || provider;
/** Q5：厂商模板候选——已选厂商时只列该厂模板（国内站/国际站等变体），未选时列全部 */
const filteredTemplates = computed(() => {
  const p = String(form.value.provider || '');
  if (!p) return providerTemplates.value;
  const scoped = providerTemplates.value.filter((t) => t.provider === p);
  return scoped.length ? scoped : providerTemplates.value;
});
const activeTemplate = computed(() => providerTemplates.value.find((t) => t.templateId === selectedTemplateId.value));
const apiFormatPath = (value?: string) =>
  apiFormats.value.find((f) => f.value === (value || 'CHAT_COMPLETIONS'))?.path || '/chat/completions';
const apiFormatShort = (value?: string) =>
  (({ CHAT_COMPLETIONS: 'Chat', ANTHROPIC_MESSAGES: 'Anthropic', RESPONSES: 'Responses' }) as Record<string, string>)[
    value || 'CHAT_COMPLETIONS'
  ] || value || 'Chat';
const isNonChatFormat = computed(() => (form.value.apiFormat || 'CHAT_COMPLETIONS') !== 'CHAT_COMPLETIONS');
const apiFormatHint = computed(() => {
  const format = apiFormats.value.find((f) => f.value === (form.value.apiFormat || 'CHAT_COMPLETIONS'));
  if (!format) return '默认 Chat Completions（OpenAI 兼容），可进对话主链';
  if (format.value === 'CHAT_COMPLETIONS') return `${format.label} · OpenAI 兼容，可进对话主链`;
  return `${format.label} · 仅支持保存后的连通测试，对话主链需 Chat Completions`;
});
/** 实际请求地址预览：与后端 AiApiFormat.requestUrl 同口径（Anthropic 的 baseUrl 带 /v1 时不重复拼） */
const apiPathPreview = computed(() => {
  const base = String(form.value.baseUrl || '').replace(/\/+$/, '');
  if (!base) return '';
  const format = form.value.apiFormat || 'CHAT_COMPLETIONS';
  if (format === 'ANTHROPIC_MESSAGES' && base.endsWith('/v1')) return `${base}/messages`;
  return `${base}${apiFormatPath(format)}`;
});
const keyPathPreview = computed(() => {
  const base = String(accessForm.value.baseUrl || '').replace(/\/+$/, '');
  if (!base) return '';
  const format = accessForm.value.apiFormat || 'CHAT_COMPLETIONS';
  if (format === 'ANTHROPIC_MESSAGES' && base.endsWith('/v1')) return `${base}/messages`;
  return `${base}${apiFormatPath(format)}`;
});
const modelLabel = (item: AiModelVO) => (item.ownedBy ? `${item.modelId} (${item.ownedBy})` : item.modelId);
const formatContext = (value?: number) => (value ? `${Math.round(value / 1000)}K` : '-');
const billingModeLabel = (mode?: string) => {
  const map: Record<string, string> = {
    OFFICIAL_TOKEN: '官方Token',
    FIXED_PER_CALL: '固定单价',
    // m3 P1-3 回修：与下拉选项/用量页统一「官方价＋每次服务费」（全角＋），三处不再漂移
    OFFICIAL_PLUS_FEE: '官方价＋每次服务费'
  };
  return map[mode || ''] || '官方Token';
};
/** v3.0 Q2-1：选了显式积分价（按量 / 按次 / 免费）就隐藏「积分倍率」行——积分价即最终价 */
const hasExplicitCreditPricing = computed(() => {
  const mode = form.value.creditPricingMode;
  return mode === 'TOKEN' || mode === 'PER_CALL' || mode === 'FREE';
});
/** 业务批4 Q4-A：调用单价字段随计费模式换语义——OFFICIAL_PLUS_FEE 下=每次服务费 */
const unitPriceHint = computed(() => {
  if (form.value.billingMode === 'OFFICIAL_PLUS_FEE') {
    return '每次调用加收的固定服务费（元）；官方价另按 token 单价计算，实扣=两者相加';
  }
  return '固定单价模式或官方 token 价格缺失时回退使用';
});
const normalizeText = (value?: string | number) =>
  String(value ?? '')
    .trim()
    .toLowerCase();
const currentTenantId = () => String(form.value.tenantId || '000000');
const createInlinePriceDraft = (): AiModelPriceForm => ({
  ...initPriceFormData,
  tenantId: currentTenantId(),
  provider: form.value.provider,
  modelName: form.value.modelName || '*',
  enabled: '1'
});
// 价格匹配评分: 厂商必须命中, 模型精确命中(20)>通配*(10), 租户精确(2)>默认000000(1); 取最高分作为生效价格
const matchPriceScore = (row: AiModelPriceVO) => {
  if (row.enabled === '0') return -1;
  if (normalizeText(row.provider) !== normalizeText(form.value.provider)) return -1;
  const model = normalizeText(form.value.modelName);
  const rowModel = normalizeText(row.modelName);
  const modelScore = rowModel === model ? 20 : rowModel === '*' ? 10 : -1;
  if (modelScore < 0) return -1;
  const tenant = normalizeText(currentTenantId());
  const rowTenant = normalizeText(row.tenantId || '000000');
  const tenantScore = rowTenant === tenant ? 2 : rowTenant === '000000' ? 1 : 0;
  return modelScore + tenantScore;
};
// 在已有 priceList 中按评分挑出当前表单对应的生效价格行(无则返回 undefined)
const findInlinePrice = () =>
  [...priceList.value]
    .map((row) => ({ row, score: matchPriceScore(row) }))
    .filter((item) => item.score >= 0)
    .sort((a, b) => b.score - a.score)[0]?.row;
const inlinePriceHint = computed(() => {
  if (!form.value.provider || !form.value.modelName) return '先选择厂商和模型后再匹配官方价格参数';
  if (inlinePriceForm.value.priceId) {
    return `当前匹配 ${inlinePriceForm.value.tenantId || '000000'} / ${inlinePriceForm.value.modelName}`;
  }
  return '当前模型暂无价格参数，保存后将新增一条可复用的官方计费配置';
});
// 同步内联价格表单: OFFICIAL_TOKEN/OFFICIAL_PLUS_FEE 计费模式才生效(批4回修 P1-1: 第三模式
// 也以官方价打底, 面板 v-if 已放行但此处早退会让编辑态恒空表单+误标"待新增价格"). 优先调
// effective API 回填持久化价格; 失败或无值时回退到本地 priceList 按 matchPriceScore 匹配,
// 仍无则建草稿(保存时新增一条)
const syncInlinePriceForm = async () => {
  if (form.value.billingMode !== 'OFFICIAL_TOKEN' && form.value.billingMode !== 'OFFICIAL_PLUS_FEE') return;
  // 优先调 effective API 加载已持久化价格(切换模型时自动回填)
  if (form.value.provider && form.value.modelName) {
    try {
      const res = await getAiEffectivePrice({
        tenantId: String(form.value.tenantId || currentTenantId()),
        provider: form.value.provider,
        modelName: form.value.modelName
      });
      if (res.data) {
        inlinePriceForm.value = {
          priceId: res.data.priceId,
          tenantId: res.data.tenantId,
          provider: res.data.provider,
          modelName: res.data.modelName,
          currency: res.data.currency,
          inputPricePerMillion: res.data.inputPricePerMillion ?? 0,
          cachedInputPricePerMillion: res.data.cachedInputPricePerMillion ?? 0,
          outputPricePerMillion: res.data.outputPricePerMillion ?? 0,
          sourceUrl: res.data.sourceUrl || '',
          enabled: res.data.enabled,
          remark: res.data.remark || ''
        };
        normalizeCurrencyInput(inlinePriceForm.value);
        return;
      }
    } catch (e) {
      // API 失败时回退到本地 priceList 匹配
    }
  }
  if (!priceList.value.length) {
    await loadPriceList();
  }
  const matched = findInlinePrice();
  inlinePriceForm.value = matched ? { ...matched } : createInlinePriceDraft();
  inlinePriceForm.value.provider = form.value.provider;
  if (!inlinePriceForm.value.modelName) {
    inlinePriceForm.value.modelName = form.value.modelName || '*';
  }
  normalizeCurrencyInput(inlinePriceForm.value);
};
// 保存内联价格: 有 priceId 走 update, 否则 add; 保存后重载 priceList 并重新同步表单
const saveInlinePrice = async () => {
  if (!form.value.provider || !inlinePriceForm.value.modelName) {
    proxy?.$modal.msgWarning('请先选择厂商和模型名称');
    return;
  }
  inlinePriceSaving.value = true;
  try {
    inlinePriceForm.value.provider = form.value.provider;
    inlinePriceForm.value.tenantId = inlinePriceForm.value.tenantId || currentTenantId();
    inlinePriceForm.value.enabled = inlinePriceForm.value.enabled || '1';
    normalizeCurrencyInput(inlinePriceForm.value);
    if (inlinePriceForm.value.priceId) {
      await updateAiModelPrice(inlinePriceForm.value);
    } else {
      await addAiModelPrice(inlinePriceForm.value);
    }
    proxy?.$modal.msgSuccess('官方计费参数已保存');
    await loadPriceList();
    await syncInlinePriceForm();
  } finally {
    inlinePriceSaving.value = false;
  }
};
// 价格自动识别: 主流模型自动查聚合库(无需URL), 国产小厂降级抓取文档URL
const detectPrice = async () => {
  priceDetecting.value = true;
  try {
    const res = await detectAiPrice({
      provider: form.value.provider || '',
      modelName: form.value.modelName || '',
      sourceUrl: inlinePriceForm.value.sourceUrl
    });
    const result = res.data;
    if (result && result.success) {
      if (result.inputPricePerMillion != null) inlinePriceForm.value.inputPricePerMillion = result.inputPricePerMillion;
      if (result.cachedInputPricePerMillion != null) inlinePriceForm.value.cachedInputPricePerMillion = result.cachedInputPricePerMillion;
      if (result.outputPricePerMillion != null) inlinePriceForm.value.outputPricePerMillion = result.outputPricePerMillion;
      if (result.currency) inlinePriceForm.value.currency = result.currency;
      normalizeCurrencyInput(inlinePriceForm.value);
      proxy?.$modal.msgSuccess(`已识别(method=${result.method}, confidence=${result.confidence}), 请核对后保存`);
    } else {
      proxy?.$modal.msgWarning(result?.message || '未能从文档识别价格, 请手动填写');
    }
  } catch (e: any) {
    proxy?.$modal.msgError('识别失败: ' + (e.message || e));
  } finally {
    priceDetecting.value = false;
  }
};

const firstBalance = (configId: number | string) => balanceResults.value[String(configId)]?.balances?.[0];
const balanceText = (configId: number | string) => {
  const info = balanceResults.value[String(configId)];
  if (!info) return '查询中';
  const first = firstBalance(configId);
  if (first?.totalBalance) return `${first.currency || 'CNY'} ${first.totalBalance}`;
  return info.message || '无标准接口';
};
const balanceTooltip = (configId: number | string) => {
  const info = balanceResults.value[String(configId)];
  if (!info) return '余额约每 30 秒自动刷新一次';
  const first = firstBalance(configId);
  if (!first) return info.message || '未返回余额明细';
  return `total=${first.totalBalance || '-'}, granted=${first.grantedBalance || '-'}, topped=${first.toppedUpBalance || '-'}`;
};
const balanceTagType = (configId: number | string): 'success' | 'warning' | 'info' | 'danger' => {
  const info = balanceResults.value[String(configId)];
  if (!info) return 'info';
  if (info.available === true) return 'success';
  if (info.available === false) return 'warning';
  return 'info';
};

// 使用类型: 标签文字 (业务批5 Q1-A：CHAT 由「对话/推理」改「AI 调用」——业务反馈术语
// 生硬且误以为与聊天选模型有关，实际是后台功能调用的兜底口径; EMBEDDING=向量化)
const useTypeLabel = (t?: string): string => {
  if (t === 'CHAT') return 'AI 调用';
  if (t === 'EMBEDDING') return '向量化';
  return t || '-';
};
/** 既有语义色 → 统一药丸四组（全站 UI 契约 §2.6：一屏只有一种药丸形态） */
const pillOf = (tone?: string): string =>
  tone === 'success' ? 'ui-pill--pos' : tone === 'warning' ? 'ui-pill--warn' : tone === 'danger' ? 'ui-pill--neg' : 'ui-pill--muted';
/** 钥匙健康级 → 药丸类（ok 绿 / warn 橙 / bad 红 / idle、none 中性） */
const keyPillClass = (level: 'none' | 'ok' | 'warn' | 'bad' | 'idle'): string =>
  level === 'ok' ? 'ui-pill--pos' : level === 'warn' ? 'ui-pill--warn' : level === 'bad' ? 'ui-pill--neg' : 'ui-pill--muted';

// 业务批(1015) Q1 拆星 + 批1015c Q1 入口收敛：defaultStarTip/handleSetDefaultForRow/
// 「默认模型」页签（defaultGroups/handleSetDefault/助手默认只读卡/PROVIDER_SHORT 徽章族）
// 一并下线——换默认入口分家（批2 Q4 搬家）：助手对话=「管理 → 规则与预算 → 模型选择」，
// 后台 AI（画像/诊断/评分/字段生成）=「用户画像 → 画像设置」

const providerTagType = (p: string): 'primary' | 'success' | 'warning' | 'danger' | 'info' => {
  const map: Record<string, 'primary' | 'success' | 'warning' | 'danger' | 'info'> = {
    OPENAI: 'success',
    DEEPSEEK: 'primary',
    QWEN: 'warning',
    ZHIPU: 'danger',
    KIMI: 'info',
    OPENCODE: 'warning',
    STEPFUN: 'success',
    SILICONFLOW: 'primary'
  };
  return map[p] || 'info';
};

// 一键预设: 选厂商后直接拉起新增弹窗并预填
const handleQuickAdd = async (provider: string) => {
  await handleAdd();
  form.value.provider = provider;
  applyPreset();
};

// 行内启用/停用切换（Q2-1：模型行开关走 before-change，取消确认时开关不误翻）
const handleToggleEnabled = async (row: AiConfigVO): Promise<boolean> => {
  const newEnabled = row.enabled === '1' ? '0' : '1';
  const action = newEnabled === '1' ? '恢复可用' : '停用';
  const tip = newEnabled === '1' ? '' : '（停用=急刹车：立即对所有人不可调）';
  try {
    await proxy?.$modal.confirm(`确认${action}厂商「${getProviderName(row.provider)}」的模型「${row.modelName}」？${tip}`);
  } catch {
    return false;
  }
  togglingId.value = row.configId;
  try {
    await updateAiConfig({ ...row, enabled: newEnabled, apiKey: '****' }, 'settings');
    proxy?.$modal.msgSuccess(`${action}成功`);
    await getList();
    return true;
  } catch {
    return false;
  } finally {
    togglingId.value = null;
  }
};
// 「更多」下拉：连通测试 / 设为默认（换星走 activate，不动 enabled）/ 删除模型
const handleSetDefault = async (row: AiConfigVO) => {
  if (row.isDefault === '1') return;
  if (row.enabled !== '1') {
    proxy?.$modal.msgWarning('停用的模型不能设为默认，请先启用');
    return;
  }
  try {
    await proxy?.$modal.confirm(`把「${row.modelName}」（${getProviderName(row.provider)}）设为默认模型？同租户同用途的旧默认会被替换。`);
  } catch {
    return;
  }
  try {
    await activateAiConfig(row.configId);
  } catch {
    return; // 拦截器已提示原因；不再往下报「已设为默认」
  }
  proxy?.$modal.msgSuccess('已设为默认');
  await getList();
};
const onModelMoreCommand = (cmd: string, row: AiConfigVO) => {
  if (cmd === 'test') {
    void handleTest(row);
  } else if (cmd === 'default') {
    void handleSetDefault(row);
  } else if (cmd === 'delete') {
    void handleDelete(row);
  }
};
const modelRowTip = (row: AiConfigVO) => {
  const parts = [
    useTypeLabel(row.useType),
    `计费：${billingModeLabel(row.billingMode)}`,
    row.accessConfigured ? '厂商钥匙' : row.apiKey === '****' ? '行内钥匙（存量）' : '未设钥匙',
    `温度 ${row.temperature ?? '-'} · 超时 ${row.timeoutSeconds ?? '-'} 秒`,
    `更新于 ${row.updateTime || '-'}`
  ];
  if (row.apiFormat && row.apiFormat !== 'CHAT_COMPLETIONS') parts.push(`接口格式：${apiFormatShort(row.apiFormat)}`);
  if (row.enabled === '1' && patrolHealth.value[row.configId]) parts.push(patrolTip(row));
  const hc = healthCheckResults.value[row.configId];
  if (hc) parts.push(`最近体检：${hc.success ? '连通' : '异常'}${hc.latencyMs ? ` ${hc.latencyMs}ms` : ''}`);
  if (row.reasoningEffort) parts.push(`思考档：${reasoningEffortLabel(row.reasoningEffort)}`);
  return parts.join(' · ');
};

// CC Switch: 批量健康检查（批A Q6 拍板 2026-10-11 + 审查回修 P1-3/P2-2）：点击先确认再体检。
// 业务批4 Q17-A（2026-10-13 拍板）：可选 configIds 子集（仅当前厂商卡）——不传=全量。
// 全量的 N 必须用无过滤口径现拉（configList 是筛选视图数，直接展示会承诺错数字）；
// 耗时按单条超时上限 60s 给诚实区间，不按乐观 2s/条承诺。
const healthCheckLoading = ref(false);
const healthCheckResults = ref<Record<string | number, AiTestResultVO>>({});
const handleHealthCheck = async (configIds?: (number | string)[]) => {
  const scoped = !!configIds && configIds.length > 0;
  let total = scoped ? configIds!.length : 0;
  if (!scoped) {
    try {
      const cnt: any = await listAiConfig({ pageNum: 1, pageSize: 1 });
      total = Number(cnt.total ?? cnt.data?.total ?? 0);
    } catch {
      total = 0; // 计数失败不阻断体检，确认文案退化为不写具体数
    }
  }
  const scopeText = scoped ? `当前筛选的 ${total} 个` : total > 0 ? `全部 ${total} 个` : '全部';
  const timeText = total > 0 ? `最快约 ${total * 2} 秒，含不可达厂商时最长可能数分钟` : '含不可达厂商时最长可能数分钟';
  try {
    await proxy?.$modal.confirm(`将对${scopeText}模型配置逐个发起真实连通检测（真实 API 调用，${timeText}），期间请勿关闭页面。是否继续？`);
  } catch {
    return; // 取消（MessageBox 取消走 catch 属预期）
  }
  healthCheckLoading.value = true;
  try {
    const res = await healthCheckAiConfigs(scoped ? configIds : undefined);
    const results = res.data || [];
    // 批C C2 P2-1：按 configId 对位——旧按下标映射，表格有筛选/翻页时 configList 与
    // 全量结果数组错位，同厂商多模型会把「异常」贴到别的行
    for (const r of results) {
      if (r.configId != null) {
        healthCheckResults.value[r.configId] = r;
      }
    }
    // 兜底：老后端未回 configId 时退回下标映射（升级窗口期兼容）
    if (results.length > 0 && results.every((r) => r.configId == null)) {
      configList.value.forEach((c, i) => {
        if (results[i]) healthCheckResults.value[c.configId] = results[i];
      });
    }
    const okCount = results.filter((r) => r.success).length;
    // Q2-A：手动体检已落巡检表，重新拉一次徽标数据源——点完马上翻绿，不再等 04:00 定时周期
    await loadPatrolHealth();
    proxy?.$modal.msgSuccess(`健康检查完成: ${okCount}/${results.length} 正常`);
  } catch (e: any) {
    proxy?.$modal.msgError(e.message || '健康检查失败');
  } finally {
    healthCheckLoading.value = false;
  }
};

/** 业务批4 Q17-A：拆分按钮箭头菜单——仅体检当前厂商卡（activeGroup 为当前选中厂商分组） */
function onHealthCheckCommand(cmd: string) {
  if (cmd === 'scoped' && activeGroup.value?.models?.length) {
    handleHealthCheck(activeGroup.value.models.map((m: AiConfigVO) => m.configId));
  }
}

// 活跃行高亮（表格版遗留：厂商中心由卡片 is-off 类承载停用态）

// ===== K 批二期：当前生效模型卡 =====
// k3 七审 P2：卡片数据源独立拉取（pageSize=200 全量，enabled 状态本地筛），不随表格筛选/分页走——
// 用户在表格里筛「停用」或翻页时，「当前生效模型」卡仍始终展示全局启用行；切换备选同样取全量
const cardConfigs = ref<AiConfigVO[]>([]);
const loadCardData = async () => {
  try {
    const res: any = await listAiConfig({ pageNum: 1, pageSize: 200 });
    cardConfigs.value = res.rows || [];
  } catch {
    cardConfigs.value = [];
  }
};

// ==================== 批5(Q1/Q2/Q4/Q7/Q8/Q11): 页签 + 能力目录自动匹配 ====================
/** 当前页签: models=模型配置(默认) / prices=价格目录(lazy 加载)；批1015c Q1 撤「默认模型」页签 */
const activeTab = ref('models');
// 菜单IA重组批3(2026-10-16): 页签写进 URL（?tab=domains 深链，旧地址 /tenant/ai-doc-domain redirect 到此）
const route = useRoute();
const router = useRouter();
const TAB_KEYS = ['models', 'prices', 'keys', 'search', 'domains'] as const;
const queryTab = String(route.query.tab || '');
if ((TAB_KEYS as readonly string[]).includes(queryTab)) {
  activeTab.value = queryTab as (typeof TAB_KEYS)[number];
}
watch(activeTab, (tab) => {
  if (route.query.tab !== tab) {
    router.replace({ query: { ...route.query, tab: tab === 'models' ? undefined : tab } });
  }
});
/**
 * 多把钥匙批（2026-11-27 补）：窄屏把当前页签滚进视野。
 * 页签凑到五个后 390 下「联网搜索」被挤出可视区（只露半个「联」字），
 * 从别处深链进来时用户看不到自己停在哪一页。
 *
 * 注意：不能用 el.scrollIntoView()——实测只把 nav 滚了 16px 就停（EP 的 tab 滚动
 * 由它自己的左右箭头按钮控制，scrollIntoView 的平滑滚动被它打断）。
 * 直接算差值改 nav-scroll 的 scrollLeft 才可靠。
 */
watch(activeTab, async (tab) => {
  await nextTick();
  // 实测：手设 scrollLeft 有效，但 EP 在 tab 激活后会用自己的逻辑重置它——
  // 所以必须排在它的更新之后。rAF 一帧不够（EP 那次重置更晚），
  // 用 setTimeout 让出微任务与 EP 的 watch 回调，再算差值。
  // 首次（immediate）还要多等：tab 宽度是挂载后才量出来的，早算拿到 0。
  const scrollToActive = () => {
    const scroll = document.querySelector('.ai-config-tabs .el-tabs__nav-scroll') as HTMLElement | null;
    const el = document.querySelector('.ai-config-tabs .el-tabs__item.is-active') as HTMLElement | null;
    if (!scroll || !el) return;
    const sr = scroll.getBoundingClientRect();
    const er = el.getBoundingClientRect();
    if (sr.width === 0 || er.width === 0) return;
    // 已经完整可见就不动（桌面上五个都放得下，滚了反而跳）
    if (er.left >= sr.left && er.right <= sr.right) return;
    // 让当前页签右边缘对齐容器右边缘（留 8px 余量）
    scroll.scrollLeft += er.right - sr.right + 8;
  };
  setTimeout(scrollToActive, 60);
  setTimeout(scrollToActive, 300); // EP 有时更晚才重置，补一发
}, { immediate: true });
/** 能力目录是否已按当前模型名命中(contextWindow 只读带出提示) */
const capabilityMatched = ref(false);

/** 模型名变更: 串「能力目录自动匹配(填 contextWindow)」与原有价格参数匹配 */
const onModelNameChange = async () => {
  await syncInlinePriceForm();
  await autoMatchCapability();
};

/** Q2/Q13: contextWindow 由能力目录按模型名自动带出(模型出厂能力, 表单只读) */
const autoMatchCapability = async () => {
  capabilityMatched.value = false;
  if (!form.value.provider || !form.value.modelName) return;
  try {
    const res = await matchAiCapability({ provider: String(form.value.provider), model: form.value.modelName });
    const cap = res.data;
    if (cap?.contextWindow) {
      form.value.contextWindow = Number(cap.contextWindow);
      capabilityMatched.value = true;
    }
    // 批C C2：最大输出同样由目录带出做默认值（与上下文不同——可手动改，用户已填则不覆盖）
    if (cap?.maxOutputTokens && form.value.configId == null) {
      form.value.maxTokens = Number(cap.maxOutputTokens);
    }
  } catch {
    // 能力目录不可达不阻断表单(保留原值), 兜底口径后端 FALLBACK 同构
  }
};

// 业务批(1015) Q1 拆星 + 批1015c Q1 入口收敛：行内★换默认与「默认模型」页签的
// defaultGroups/handleSetDefault/助手默认只读卡一并下线——换默认入口分家（批2 Q4 搬家）：
// 助手对话=「管理 → 规则与预算 → 模型选择」，后台 AI=「用户画像 → 画像设置」

const modalFeedback = async (msg: string) => {
  proxy?.$modal.msgSuccess(msg);
};

const priceText = (vo: AiConfigVO) => {
  // 符号跟 vo.currency 走（785be8ce E2E-3 同源：USD 行显示 $ 不误导）
  const sym = vo.currency === 'USD' ? '$' : '¥';
  // 业务批4 Q4-A：官方价＋服务费=双段展示（官方按量价＋每次服务费）
  if (vo.billingMode === 'OFFICIAL_PLUS_FEE') {
    const fee = vo.unitPricePerCall != null ? `${sym}${Number(vo.unitPricePerCall).toFixed(4)}/次服务费` : '服务费未设';
    const base = vo.inputPricePerMillion != null ? `${sym}${Number(vo.inputPricePerMillion).toFixed(2)}/百万` : '';
    return base ? `${base}＋${fee}` : fee;
  }
  if (vo.billingMode === 'OFFICIAL_TOKEN' && vo.inputPricePerMillion != null) {
    return `${sym}${Number(vo.inputPricePerMillion).toFixed(2)}/百万`;
  }
  if (vo.unitPricePerCall != null && Number(vo.unitPricePerCall) === 0) return '免费';
  if (vo.unitPricePerCall != null) return `¥${Number(vo.unitPricePerCall).toFixed(4)}/次`;
  return '';
};

/** 页签激活时按需加载: 价格目录页签拉价格表（批1015c Q1 撤「默认模型」页签, defaults 分支同删） */
const ensureTabData = async (tab: string) => {
  if (tab === 'search') {
    // 多把钥匙批 Q1=1：搜索独立成页签后自己拉数据（失败静默成空表，空表文案已写明「还没接入」）
    void loadSearchRows();
  } else if (tab === 'keys') {
    // Q5：首次进钥匙管理页签——默认定位当前选中厂商（模型配置页的厂商卡），租户落"我的租户"
    if (!keysProvider.value) {
      keysProvider.value = (activeGroup.value?.provider ?? vendorGroups.value[0]?.provider ?? keysVendorOptions.value[0]?.provider ?? '') as AiProvider;
      await onKeysProviderChange();
    } else if (!keyList.value.length && !keysLoading.value) {
      await onKeysFilterChange();
    }
  } else if (tab === 'prices') {
    await loadPriceList();
  }
};
watch(activeTab, (tab) => {
  void ensureTabData(tab);
});
// ==================== 批5 结束 ====================

// ===== K 批二期：高级折叠（技术参数不出现在默认视线，有自定义值自动展开+徽标） =====
const advancedOpen = ref<string[]>([]);
const accessOpen = ref<string[]>([]);
// 与 initFormData 缺省值逐项对比，差一项算一项；价格面板只对与缺省不同的数值字段计数
// （k3 七审 P2：priceId 存在本身不算自定义——编辑老配置时价格行总会回填，按 priceId 计数
// 会让所有配过价格的配置永远亮徽标）
const countAdvancedCustom = (src: Partial<AiConfigForm>, price: Partial<AiModelPriceForm> = {}): number => {
  let n = 0;
  if (src.contextWindow !== initFormData.contextWindow) n++;
  if (src.temperature !== initFormData.temperature) n++;
  if (src.timeoutSeconds !== initFormData.timeoutSeconds) n++;
  if ((src.reasoningEffort || '') !== (initFormData.reasoningEffort || '')) n++;
  if (src.billingMode !== initFormData.billingMode) n++;
  if (src.unitPricePerCall !== initFormData.unitPricePerCall) n++;
  if (src.serviceFeeRate !== initFormData.serviceFeeRate) n++;
  if (src.balanceQueryEnabled !== initFormData.balanceQueryEnabled) n++;
  if ((src.creditPricingMode || '') !== '') n++;
  if (src.creditInputPerMillion != null) n++;
  if (src.creditCachedInputPerMillion != null) n++;
  if (src.creditOutputPerMillion != null) n++;
  if (src.creditPerCall != null) n++;
  if ((price.inputPricePerMillion ?? 0) !== initPriceFormData.inputPricePerMillion) n++;
  if ((price.cachedInputPricePerMillion ?? 0) !== initPriceFormData.cachedInputPricePerMillion) n++;
  if ((price.outputPricePerMillion ?? 0) !== initPriceFormData.outputPricePerMillion) n++;
  return n;
};
const advancedCustomCount = computed(() => countAdvancedCustom(form.value, inlinePriceForm.value));
const reasoningEffortLabel = (v?: string) =>
  (({ low: 'Low（快速思考）', medium: 'Medium（中等思考）', high: 'High（深度思考）', max: 'Max（最大思考）' }) as Record<string, string>)[v || ''] ||
  '关闭';

const loadProviders = async () => {
  // Q5：模板/格式字典与厂商预设并行拉——任一失败不拖垮页面（下拉退化为手填）
  const [presetRes, tplRes, fmtRes] = await Promise.allSettled([
    listAiProviderPresets(),
    listAiProviderTemplates(),
    listAiApiFormats()
  ]);
  providerOptions.value = presetRes.status === 'fulfilled' ? presetRes.value.data || [] : [];
  providerTemplates.value = tplRes.status === 'fulfilled' ? tplRes.value.data || [] : [];
  apiFormats.value =
    fmtRes.status === 'fulfilled' && fmtRes.value.data?.length
      ? fmtRes.value.data
      : [
          { value: 'CHAT_COMPLETIONS', label: 'Chat Completions（OpenAI 兼容）', path: '/chat/completions' },
          { value: 'ANTHROPIC_MESSAGES', label: 'Anthropic Messages', path: '/v1/messages' },
          { value: 'RESPONSES', label: 'OpenAI Responses', path: '/responses' }
        ];
  // 同时加载厂商字典(供下拉显示)
  try {
    const dictRes = await listAiProviderDicts();
    providerDictOptions.value = dictRes.data || [];
  } catch (e) {
    providerDictOptions.value = [];
  }
};

const remoteTenantSearch = async (query: string) => {
  tenantLoading.value = true;
  try {
    const res = await listTenant({
      pageNum: 1,
      pageSize: 20,
      tenantId: query || '',
      contactUserName: '',
      contactPhone: '',
      companyName: ''
    });
    tenantOptions.value = res.rows || [];
  } finally {
    tenantLoading.value = false;
  }
};

const getList = async () => {
  loading.value = true;
  loadError.value = false;
  try {
    const res = (await listAiConfig(queryParams.value)) as any;
    configList.value = res.rows || [];
    total.value = res.total || 0;
    // Q3-1：先拉全量钥匙并集（失败降级为仅模型厂商，不阻断整页），再派生厂商分组/计数
    await loadAccessOverview();
    // 卡片数据源独立拉取（k3 七审 P2），失败不阻塞表格主流程
    loadCardData();
    // AI 缺口批 Q9：巡检徽标只读独立拉取，同款失败静默（巡检表没数据=徽标不展示）
    loadPatrolHealth();
    await refreshBalances();
  } catch (e) {
    console.warn('[ai-config] 模型与钥匙列表加载失败:', e);
    loadError.value = true;
    configList.value = [];
    total.value = 0;
  } finally {
    loading.value = false;
  }
};

/* ===== AI 缺口批 Q9：04:00 巡检健康徽标（configId → 最新巡检行） ===== */
const patrolHealth = ref<Record<string, AiModelHealthRow>>({});
const loadPatrolHealth = async () => {
  try {
    const res: any = await getAiModelHealthLatest();
    patrolHealth.value = res?.data || {};
  } catch {
    patrolHealth.value = {};
  }
};
const patrolTip = (row: AiConfigVO) => {
  const h = patrolHealth.value[row.configId];
  if (!h) return '';
  const when = h.checkTime ? String(h.checkTime).replace('T', ' ').slice(0, 16) : '-';
  if (h.status === 'OK') {
    return `每日 04:00 自动巡检：正常${h.latencyMs ? `（${h.latencyMs}ms）` : ''} · ${when}`;
  }
  return `每日 04:00 自动巡检：连续 ${h.failStreak || 1} 天失败 · ${h.detail || '原因未知'} · ${when}`;
};

const loadPriceList = async () => {
  priceLoading.value = true;
  try {
    const res: any = await listAiModelPrice(priceQuery);
    priceList.value = res.rows || [];
    priceTotal.value = res.total || 0;
  } finally {
    priceLoading.value = false;
  }
};

const openPriceDialog = (row?: AiModelPriceVO) => {
  priceForm.value = row ? { ...row } : { ...initPriceFormData };
  if (!priceForm.value.provider && providerOptions.value[0]) {
    priceForm.value.provider = providerOptions.value[0].provider;
  }
  normalizeCurrencyInput(priceForm.value);
  priceDialog.visible = true;
  priceDialog.title = row ? '修改价格参数' : '新增价格参数';
};

/** Q6：价格来源徽标——手工锁定优先展示，其次按同步/导入来源 */
const priceSourceLabel = (row: AiModelPriceVO) => {
  if (row.manualOverride === '1') {
    if (row.priceSource === 'IMPORT') return '导入锁定';
    if (row.priceSource === 'MODELS_DEV') return '同步锁定';
    return '手工';
  }
  if (row.priceSource === 'MODELS_DEV') return 'models.dev';
  if (row.priceSource === 'IMPORT') return 'JSON 导入';
  return '手工';
};
const priceSourceTagType = (row: AiModelPriceVO) => {
  if (row.manualOverride === '1') {
    if (row.priceSource === 'IMPORT') return 'warning';
    if (row.priceSource === 'MODELS_DEV') return 'success';
    return 'primary';
  }
  if (row.priceSource === 'MODELS_DEV') return 'success';
  if (row.priceSource === 'IMPORT') return 'warning';
  return 'info';
};
const priceSourceTip = (row: AiModelPriceVO) => {
  const locked = row.manualOverride === '1';
  if (row.priceSource === 'MODELS_DEV') {
    const when = row.lastSyncedAt ? ` · ${String(row.lastSyncedAt).replace('T', ' ').slice(0, 16)}` : '';
    return locked ? `models.dev 同步${when} · 已锁定，后续同步跳过本行` : `models.dev 同步${when} · 未锁定，下次同步会覆盖`;
  }
  if (row.priceSource === 'IMPORT') {
    return locked ? 'JSON 导入 · 已锁定，同步/导入都不覆盖' : 'JSON 导入 · 未锁定，下次导入或同步会覆盖';
  }
  return locked ? '手工录入 · 已锁定，同步不覆盖' : '手工录入 · 未锁定，可被同步覆盖';
};

const priceSyncing = ref(false);
const onSyncModelsDev = async () => {
  priceSyncing.value = true;
  try {
    const res = await syncAiModelPricesFromModelsDev();
    const d = res.data;
    proxy?.$modal.msgSuccess(
      `同步完成：新增 ${d?.inserted ?? 0} 条、更新 ${d?.updated ?? 0} 条、跳过 ${d?.skipped ?? 0} 条（手工锁定 / 未匹配）。官方价按美元录入，人民币模型请用「JSON 导入」或手工改价`
    );
    await loadPriceList();
  } finally {
    priceSyncing.value = false;
  }
};

const importDialog = reactive<DialogOption>({ visible: false, title: '' });
const importSubmitting = ref(false);
const importForm = reactive({ json: '' });
const importJsonSample = `[
  { "provider": "DEEPSEEK", "modelName": "deepseek-chat", "input": 2, "output": 8, "currency": "CNY", "manualOverride": true }
]`;
const openImportDialog = () => {
  importDialog.visible = true;
};
const submitImport = async () => {
  let parsed: any;
  try {
    parsed = JSON.parse(importForm.json || '[]');
  } catch {
    proxy?.$modal.msgError('JSON 解析失败，请检查括号/引号是否完整');
    return;
  }
  const list = Array.isArray(parsed) ? parsed : parsed?.prices;
  if (!Array.isArray(list) || !list.length) {
    proxy?.$modal.msgWarning('请粘贴价格数组，或 {"prices":[...]} 形式');
    return;
  }
  importSubmitting.value = true;
  try {
    const res = await importAiModelPrices({ prices: list });
    const d = res.data;
    proxy?.$modal.msgSuccess(`导入完成：新增 ${d?.inserted ?? 0} 条、更新 ${d?.updated ?? 0} 条、跳过 ${d?.skipped ?? 0} 条`);
    importDialog.visible = false;
    importForm.json = '';
    await loadPriceList();
  } finally {
    importSubmitting.value = false;
  }
};

const submitPriceForm = async () => {
  if (!priceForm.value.provider || !priceForm.value.modelName) {
    proxy?.$modal.msgWarning('请填写厂商和模型名称');
    return;
  }
  // N2-#9b: 提交防抖(连点第二次按不下去, 不触发防重拦截弹窗)
  if (priceSubmitting.value) return;
  priceSubmitting.value = true;
  try {
    normalizeCurrencyInput(priceForm.value);
    if (priceForm.value.priceId) {
      await updateAiModelPrice(priceForm.value);
    } else {
      await addAiModelPrice(priceForm.value);
    }
    proxy?.$modal.msgSuccess('价格参数已保存');
    priceDialog.visible = false;
    await loadPriceList();
  } finally {
    priceSubmitting.value = false;
  }
};

const handleDeletePrice = async (row: AiModelPriceVO) => {
  try {
    await confirmDanger(`确认删除价格参数「${row.provider}/${row.modelName}」？`);
  } catch {
    return;
  }
  await delAiModelPrice(row.priceId);
  proxy?.$modal.msgSuccess('删除成功');
  await loadPriceList();
};

// 刷新余额（业务批3-② #13 五连修）：纯轮询链路（getList 后与 30s 定时都走这里，恒静默）——
// 失败不降级逐卡探测（根治"批量失败→逐卡 probe 需 edit 权限→403 连环弹"的降级风暴）；
// 401 静默停表（stoppedByAuth 粘性，防切页签回来空转）；单配置「查余额」按钮走 handleProbeBalance
// 单卡 probe API（非静默、失败有弹窗），不经此函数。
// k3 七审 P2: 查询范围=当前页 ∪ 卡片区启用行(独立拉取的启用行可能在其它页, 余额也须覆盖)
const refreshBalances = async () => {
  if (!ownerGate.value) {
    balanceResults.value = {};
    return;
  }
  const scope = [...configList.value, ...cardConfigs.value.filter((c) => !configList.value.some((r) => r.configId === c.configId))];
  const queryableConfigs = scope.filter((item) => item.balanceQueryEnabled !== '0');
  const queryableIds = queryableConfigs.map((item) => item.configId);
  if (!queryableIds.length) {
    balanceResults.value = {};
    return;
  }
  try {
    const res = await getAiBalances(queryableIds, true);
    balanceResults.value = res.data || {};
  } catch (e: any) {
    // 登录过期：立即停表并置粘性标志（重登回来 onActivated 清除），静默退出不打扰
    if (isBusinessErrorCode(e, 401)) {
      stoppedByAuth = true;
      stopBalancePolling();
      return;
    }
    // 轮询失败：卡片标查询失败（UI 已有态），等 30s 后下一轮自愈；不降级不弹错
    const fallback: AiBalanceMap = {};
    queryableIds.forEach((id) => {
      fallback[String(id)] = { available: false, message: '查询失败', balances: [] };
    });
    balanceResults.value = fallback;
    console.warn('[ai-config] 余额轮询失败:', e?.message || e);
  }
};

const startBalancePolling = () => {
  if (balanceTimer || !ownerGate.value) return;
  // 业务批3-②(#13): 5s→30s——每 5s 真打厂商 API 既刷存在感又耗配额，30s 足够看清趋势
  balanceTimer = setInterval(() => refreshBalances(), 30000);
};

const stopBalancePolling = () => {
  if (balanceTimer) {
    clearInterval(balanceTimer);
    balanceTimer = undefined;
  }
};

// 业务批3-②(#13): 浏览器标签页不可见时停轮询（省厂商外呼），回来恢复；
// 三重门控 startIfVisible 统一起表口径（可见 + 页面活跃 + 未因登录过期停表）——
// pageActive 防 keep-alive 缓存页被 visibility 意外拉起；stoppedByAuth 粘性防 401 后
// 切页签/路由往返空转（重登后 onActivated 清除重新起表）。
// 四席终审 P1-2 回修：标志置位与监听挂载必须在 onMounted 同步段先行——async await 期间
// 组件可能已失活/卸载，续跑回调再起表会复活定时器；getList 抛错也不能跳过起表（否则永不起）。
let pageActive = false;
let stoppedByAuth = false;
const startIfVisible = () => {
  if (ownerGate.value && document.visibilityState !== 'hidden' && pageActive && !stoppedByAuth) {
    startBalancePolling();
  }
};
const onVisibilityChange = () => {
  if (document.visibilityState === 'hidden') {
    stopBalancePolling();
  } else {
    startIfVisible();
  }
};

const handleQuery = () => {
  queryParams.value.pageNum = 1;
  getList();
};

const resetQuery = () => {
  queryFormRef.value?.resetFields();
  queryParams.value.tenantId = undefined;
  queryParams.value.provider = undefined;
  queryParams.value.useType = undefined;
  queryParams.value.enabled = undefined;
  modelSearch.value = '';
  syncFilterDraftFromQuery();
  handleQuery();
};

// ===== R1(2026-10-10 拍板A) 厂商中心 =====
/** 当前选中厂商（空=自动落第一家）； getList 后被 watch 自动校正到有效值 */
const activeVendorCode = ref('');
/** Q3-1：按租户缓存的全量钥匙（GET /ai-config/access/list-all，只含掩码），厂商并集/角标/只读摘要都看这一份 */
const tenantAccessRows = ref<Record<string, AiProviderAccessVO[]>>({});
const accessKeysError = ref(false);
/** 部分租户的钥匙没取到：已取到的照常用，左栏给一句提示 */
const accessKeysPartial = ref(false);
const accessKeysLoading = ref(false);
let accessSeq = 0;

/** 左栏厂商列表=并集（有模型 ∪ 有钥匙，0 模型但有钥匙的厂商保留；都没的不出现） */
const vendorGroups = computed<VendorGroup[]>(() =>
  buildVendorGroups(configList.value, tenantAccessRows.value, {
    providerFilter: queryParams.value.provider ? String(queryParams.value.provider) : undefined,
    tenantFilter: queryParams.value.tenantId ? String(queryParams.value.tenantId) : undefined
  })
);

/** 钥匙管理页签厂商下拉：并集来源（0 模型但有钥匙的厂商也能选到并管理） */
const keysVendorOptions = computed<Array<{ provider: string; label: string }>>(() => {
  const providers: string[] = [];
  const seen = new Set<string>();
  const add = (p: string) => {
    if (!p || seen.has(p)) return;
    seen.add(p);
    providers.push(p);
  };
  vendorGroups.value.forEach((g) => add(g.provider));
  Object.values(tenantAccessRows.value).forEach((rows) => (rows || []).forEach((r) => add(String(r.provider || ''))));
  configList.value.forEach((m) => add(String(m.provider || '')));
  return providers.map((provider) => ({ provider, label: getProviderName(provider) }));
});

/** 全部租户的 id（平台管理员）：钥匙并集要逐租户拉——只配了钥匙、一个模型都没有的租户也得算进来。
 *  没有租户清单权限就不拉，退回「我的租户 + 当前页模型的租户」。 */
const keyTenantOptionIds = ref<string[]>([]);
const loadKeyTenantOptions = async () => {
  if (!checkPermi(['system:tenant:list'])) return;
  try {
    const res = await listTenant({ pageNum: 1, pageSize: 500, tenantId: '', contactUserName: '', contactPhone: '', companyName: '' });
    keyTenantOptionIds.value = (res.rows || []).map((t) => String(t.tenantId || '')).filter(Boolean);
  } catch {
    /* 清单拿不到就按「我的租户 + 模型所属租户」拉，不阻断整页 */
  }
};

/** 逐租户拉全量钥匙（同一时刻最多 4 个在飞，租户多时不撞接口限流）；单个租户失败不拖垮其余 */
async function fetchKeysForTenants(tenantIds: string[]): Promise<KeyTenantResult[]> {
  return mapInBatches(tenantIds, 4, async (tid) => {
    try {
      const res = await listAllAiProviderAccessKeys({ tenantId: tid });
      return { tid, ok: true, rows: (res?.data ?? []) as AiProviderAccessVO[] };
    } catch {
      return { tid, ok: false, rows: [] as AiProviderAccessVO[] };
    }
  });
}

/**
 * 拉钥匙并集（Q3-1）：带租户筛选只拉这一家；否则拉全部租户（清单 + 我的租户 + 当前页模型的租户）。
 * 全部失败才降级为仅模型厂商；部分失败先用取到的，左栏提示计数可能偏少。
 */
async function loadAccessOverview() {
  if (!keyTenantOptionIds.value.length) await loadKeyTenantOptions();
  const tenantIds = resolveKeyTenants({
    queryTenant: String(queryParams.value.tenantId || ''),
    myTenant: String(myTenantId.value || ''),
    tenantOptionIds: keyTenantOptionIds.value,
    modelTenantIds: configList.value.map((m) => String(m.tenantId || ''))
  });
  const seq = ++accessSeq;
  if (!tenantIds.length) {
    tenantAccessRows.value = {};
    accessKeysError.value = false;
    accessKeysPartial.value = false;
    accessKeysLoading.value = false;
    return;
  }
  accessKeysLoading.value = true;
  try {
    const results = await fetchKeysForTenants(tenantIds);
    if (seq !== accessSeq) return;
    const merged = mergeKeyResults(results);
    tenantAccessRows.value = merged.rowsByTenant;
    accessKeysError.value = merged.allFailed;
    accessKeysPartial.value = merged.partialFailed;
  } finally {
    if (seq === accessSeq) {
      accessKeysLoading.value = false;
    }
  }
}

/** 钥匙增删改/启停后：重拉该租户全量并集，厂商卡计数/角标/只读摘要同步刷新 */
async function refreshKeyBadge(tenantId: string, _provider: string) {
  if (!tenantId) return;
  try {
    const res = await listAllAiProviderAccessKeys({ tenantId });
    const rows = (res?.data ?? []) as AiProviderAccessVO[];
    tenantAccessRows.value = { ...tenantAccessRows.value, [tenantId]: rows };
  } catch {
    /* 静默：下次 getList / 重试再校准，不阻断其它操作 */
  }
}

/**
 * 删除确认要的「全部租户钥匙」：没筛租户就用缓存；筛了租户时缓存里只有那一家的钥匙，
 * 删前按全部租户现查一次（取不全时交给文案说明「无法确认」）。
 */
async function loadKeyRowsForDeleteConfirm(): Promise<{ rows: Record<string, AiProviderAccessVO[]>; unknown: boolean }> {
  if (!String(queryParams.value.tenantId || '').trim()) {
    return { rows: tenantAccessRows.value, unknown: false };
  }
  const tenantIds = resolveKeyTenants({
    queryTenant: '',
    myTenant: String(myTenantId.value || ''),
    tenantOptionIds: keyTenantOptionIds.value,
    modelTenantIds: []
  });
  const merged = mergeKeyResults(await fetchKeysForTenants(tenantIds));
  return { rows: merged.rowsByTenant, unknown: merged.allFailed || merged.partialFailed };
}

// 默认选中=第一家厂商（列表含模型或钥匙并集，零操作即见真数据）
const activeGroup = computed(() => vendorGroups.value.find((g) => g.provider === activeVendorCode.value) ?? vendorGroups.value[0] ?? null);
function selectVendor(provider: string) {
  activeVendorCode.value = provider;
  ids.value = [];
}
watch(activeGroup, (g) => {
  if (g && g.provider !== activeVendorCode.value) {
    activeVendorCode.value = g.provider;
  }
});
function mobileVendorLabel(g: VendorGroup) {
  return `${getProviderName(g.provider)} · ${vendorNavMetaText(g)}`;
}

/* ===== 厂商详情租户口径（2026-12-15 K-1 保留；Q3-1 起租户并集含钥匙行） ===== */
const activeGroupTenants = computed(() => activeGroup.value?.tenants ?? []);
const activeGroupKeysTenantId = computed(() => {
  const g = activeGroup.value;
  if (!g) {
    return '';
  }
  const tenants = activeGroupTenants.value;
  const mine = String(myTenantId.value || '');
  if (!tenants.length) {
    return mine;
  }
  return mine && tenants.includes(mine) ? mine : tenants[0];
});
const activeGroupKeyRows = computed(() => activeGroup.value?.keyRows ?? []);
/** 厂商头/只读摘要共用的钥匙数（并集全部租户） */
const activeGroupKeySummary = computed(() => {
  if (!activeGroup.value) return '';
  if ((accessKeysError.value || accessKeysPartial.value) && !activeGroupKeyRows.value.length) return '钥匙数暂时取不到';
  return formatKeyCountSummary(activeGroupKeyRows.value);
});
const activeGroupKeyProbe = computed(() => summarizeKeyProbes(activeGroupKeyRows.value));
/** 去钥匙管理页签，尽量带上当前租户/厂商筛选（Q2-1 统一入口） */
const goProviderKeys = async () => {
  const g = activeGroup.value;
  if (!g) return;
  keysProvider.value = g.provider;
  const tenants = keysTenantOptions.value.map((t) => String(t.tenantId));
  if (tenants.length > 1) {
    keysTenantId.value = KEYS_ALL_TENANTS;
  } else {
    const preferred = activeGroupKeysTenantId.value || String(myTenantId.value || '');
    keysTenantId.value = tenants.includes(preferred) ? preferred : tenants[0] || preferred;
  }
  activeTab.value = 'keys';
  await reloadKeysView();
};

/* ===== 2026-12-17 模型倍率板 Q2-1：展示用倍率（厂商详情头部） =====
 * 每租户每厂商一个值，多把钥匙共用；读取/保存都走 (activeGroupKeysTenantId, activeGroup.provider)。
 * 2026-12-31 定价优化批 D15：与定价中心同名易混，改名「展示用倍率（不参与扣费）」；
 * 保存后重拉列表，模型卡最终倍率随之更新；本值只作展示，不改钱包/积分实际扣费（实际扣费按定价中心三层倍率只取一层）。 */
const providerRateValue = ref(1);
const providerRateLoading = ref(false);
const providerRateSaving = ref(false);
let providerRateSeq = 0;
const canEditProviderRate = computed(() => ownerGate.value && checkPermi(['smartdock:ai:edit']));
async function loadProviderRate() {
  const g = activeGroup.value;
  const tid = activeGroupKeysTenantId.value;
  const seq = ++providerRateSeq;
  if (!g || !tid) {
    providerRateValue.value = 1;
    providerRateLoading.value = false;
    return;
  }
  providerRateLoading.value = true;
  try {
    const res: any = await getAiProviderRate({ tenantId: tid, provider: g.provider });
    if (seq !== providerRateSeq) {
      return;
    }
    const value = Number(res?.data?.providerMultiplier ?? 1);
    providerRateValue.value = Number.isFinite(value) ? value : 1;
  } catch {
    if (seq === providerRateSeq) {
      providerRateValue.value = 1;
    }
  } finally {
    if (seq === providerRateSeq) {
      providerRateLoading.value = false;
    }
  }
}
async function onSaveProviderRate() {
  const g = activeGroup.value;
  const tid = activeGroupKeysTenantId.value;
  if (!g || !tid || !canEditProviderRate.value) {
    return;
  }
  const value = Number(providerRateValue.value);
  if (!Number.isFinite(value) || value < 0.01 || value > 100) {
    proxy?.$modal.msgError('展示用倍率须在 0.01 到 100 之间');
    return;
  }
  providerRateSaving.value = true;
  try {
    await saveAiProviderRate({ tenantId: tid, provider: g.provider, providerMultiplier: value });
    proxy?.$modal.msgSuccess('展示用倍率已保存（不参与扣费）');
    await loadProviderRate();
    await getList();
  } catch (e) {
    proxy?.$modal.msgError((e as { msg?: string })?.msg || '保存失败，请稍后再试');
  } finally {
    providerRateSaving.value = false;
  }
}
function rateTip(row: AiConfigVO) {
  if (row.free === true) {
    return '免费档：展示用倍率固定 0.00x（不参与扣费）';
  }
  if (row.costKnown === false || row.finalMultiplier == null) {
    return '缺 CNY 价目，算不出倍率（界面显示 —，不编 0）；去价格目录补价后自动恢复';
  }
  if (row.rateUnderflow === true) {
    return '正成本但倍率低于 0.01（界面显示 <0.01x，与免费档 0.00x 区分；不参与扣费）';
  }
  return `展示用倍率 ${Number(row.providerMultiplier ?? 1).toFixed(2)} × 模型倍率 ${Number(row.modelMultiplier ?? 0).toFixed(2)}（仅作展示，实际扣费按定价中心的三层倍率只取一层）`;
}
watch(
  [() => activeGroup.value?.provider, activeGroupKeysTenantId],
  () => {
    void loadProviderRate();
  },
  { immediate: true }
);
/* ===== 2026-12-09 Q3-1：整厂删除（厂商卡头部「⋯」→ 删除这个厂商…） =====
 * 影响面（模型/钥匙数量与名单）来自 dryRun 预检；助手默认/后台默认槽指向待删模型时
 * 后端拦阻（blocked + 人话原因），确认键置灰。真实删除=软删该厂全部模型+钥匙并清钥匙池。
 * 2026-12-26 Q3-1：租户清单取并集（0 模型但有钥匙的厂商也能删）。 */
const vendorDelete = reactive({
  open: false,
  submitting: false,
  previewing: false,
  previewError: false,
  tenantId: '',
  tenantOptions: [] as string[],
  provider: '',
  providerName: '',
  modelCount: 0,
  keyCount: 0,
  modelNames: '',
  keyLabels: '',
  blocked: false,
  blockers: [] as string[]
});
const vendorDeleteCancelRef = ref<any>(null);
function focusVendorDeleteCancel() {
  nextTick(() => {
    const el = vendorDeleteCancelRef.value?.$el ?? vendorDeleteCancelRef.value;
    (el as HTMLElement | undefined)?.focus?.();
  });
}
function tenantOptionLabel(t: string) {
  return t === String(myTenantId.value) ? `本租户（${t}）` : `租户 ${t}`;
}
function onVendorMoreCommand(cmd: string) {
  if (cmd === 'delete') {
    openVendorDelete();
  }
}
function openVendorDelete() {
  const g = activeGroup.value;
  if (!g) {
    return;
  }
  const tenants = [...new Set(g.tenants.filter(Boolean))];
  vendorDelete.provider = g.provider;
  vendorDelete.providerName = getProviderName(g.provider);
  vendorDelete.tenantOptions = tenants.length ? tenants : [String(myTenantId.value || '')].filter(Boolean);
  vendorDelete.tenantId = vendorDelete.tenantOptions.includes(String(myTenantId.value))
    ? String(myTenantId.value)
    : vendorDelete.tenantOptions[0] || '';
  // 换厂商/重新打开：先清掉上一次的数字与名单，避免旧值被当成本次影响面
  vendorDelete.modelCount = 0;
  vendorDelete.keyCount = 0;
  vendorDelete.modelNames = '';
  vendorDelete.keyLabels = '';
  vendorDelete.blocked = false;
  vendorDelete.blockers = [];
  vendorDelete.previewError = false;
  vendorDelete.open = true;
  void loadVendorDeletePreview(true);
}
async function loadVendorDeletePreview(refreshKeys = false) {
  if (!vendorDelete.provider || !vendorDelete.tenantId) {
    return;
  }
  vendorDelete.previewing = true;
  vendorDelete.previewError = false;
  try {
    if (refreshKeys) {
      await refreshKeyBadge(vendorDelete.tenantId, vendorDelete.provider);
    }
    const res: any = await deleteAiProviderAccess({
      tenantId: vendorDelete.tenantId,
      provider: vendorDelete.provider,
      dryRun: true
    });
    const d: AiProviderDeleteVO = res?.data ?? res;
    vendorDelete.modelCount = Number(d?.modelCount ?? 0);
    vendorDelete.keyCount = Number(d?.keyCount ?? 0);
    vendorDelete.blocked = d?.blocked === true;
    vendorDelete.blockers = Array.isArray(d?.blockers) ? d.blockers : [];
    const group = vendorGroups.value.find((x) => x.provider === vendorDelete.provider);
    const keys = (group?.keyRows ?? []).filter((k) => String(k.tenantId) === vendorDelete.tenantId);
    vendorDelete.keyLabels = keys.map((k) => k.label || `钥匙 ${k.id}`).join('、');
    vendorDelete.modelNames =
      (group?.models ?? [])
        .filter((m) => String(m.tenantId) === vendorDelete.tenantId)
        .map((m) => m.modelName)
        .join('、') || '';
  } catch (e: any) {
    vendorDelete.previewError = true;
    vendorDelete.blocked = false;
    vendorDelete.blockers = [];
    proxy?.$modal.msgError(e?.msg || '影响面预检失败');
  } finally {
    vendorDelete.previewing = false;
  }
}
async function confirmVendorDelete() {
  if (vendorDelete.blocked || vendorDelete.previewing || vendorDelete.previewError) {
    return;
  }
  vendorDelete.submitting = true;
  try {
    const res: any = await deleteAiProviderAccess({
      tenantId: vendorDelete.tenantId,
      provider: vendorDelete.provider,
      dryRun: false
    });
    const d: AiProviderDeleteVO = res?.data ?? res;
    proxy?.$modal.msgSuccess(`已删除 ${Number(d?.deletedModels ?? 0)} 个模型、${Number(d?.deletedKeys ?? 0)} 把钥匙`);
    vendorDelete.open = false;
    await getList();
  } catch (e: any) {
    proxy?.$modal.msgError(e?.msg || '删除失败');
    // 409=默认模型拦阻：重新预检，确认键保持置灰
    void loadVendorDeletePreview();
  } finally {
    vendorDelete.submitting = false;
  }
}

interface KeyBadgeInfo {
  level: 'none' | 'ok' | 'warn' | 'bad' | 'idle';
  total: number;
  /** Q6：本租户（登录租户）把数 */
  own: number;
  /** Q6：其他租户把数（角标显示 own+others） */
  others: number;
  enabled: number;
  /** 角标短文案 */
  text: string;
  /** tooltip 逐把分解 */
  tip: string;
}
/** 聚合某厂商组全部钥匙 → 角标信息（Q2-1 起直接取并集 keyRows，与只读摘要同一口径）。
 * 定级：全停用或启用中的全查失败=红；部分停用/部分查失败=橙；全部启用且全部探测 OK=绿；
 * 有钥匙但还没探测过=中性（不冒充绿）。零钥匙=灰。 */
function keyBadgeOf(g: VendorGroup): KeyBadgeInfo {
  const keys = g.keyRows;
  const total = keys.length;
  // Q6：按租户拆 own/others；tip 附各租户把数明细（租户名从租户选项带出，带不出显编号）
  const myTenant = String(useUserStore().tenantId || '');
  const own = keys.filter((k) => String(k.tenantId) === myTenant).length;
  const others = Math.max(0, total - own);
  if (!total) {
    return { level: 'none', total: 0, own: 0, others: 0, enabled: 0, text: '未配钥匙', tip: '该厂商还没有配置任何钥匙' };
  }
  const enabledKeys = keys.filter((k) => k.enabled !== '0');
  const failedKeys = enabledKeys.filter((k) => keyProbeState(k) === 'FAILED');
  const probe = summarizeKeyProbes(keys);
  const allStopped = enabledKeys.length === 0;
  const allFailed = enabledKeys.length > 0 && failedKeys.length === enabledKeys.length;
  const level: KeyBadgeInfo['level'] =
    allStopped || allFailed
      ? 'bad'
      : failedKeys.length > 0 || enabledKeys.length < total
        ? 'warn'
        : probe.ok === total
          ? 'ok'
          : 'idle';
  const suffix = allStopped ? '全停用 ⚠' : allFailed ? '启用中全失败 ⚠' : probe.text;
  const tip = keys
    .map((k) => {
      const state = k.enabled === '0' ? '已停用' : '启用';
      const bal = k.balanceStatus === 'OK' && k.balanceAmount != null ? ` · ${keyBalanceLabel(k)}` : '';
      return `${k.label || '未命名'} ${k.apiKeyMask || ''}：${state} · ${keyProbeLabel(k)}${bal}`;
    })
    .join('；');
  const tenantBreak = g.tenants
    .map((tid) => {
      const n = keys.filter((k) => String(k.tenantId) === tid).length;
      if (!n) {
        return '';
      }
      const hit = tenantOptions.value.find((t) => t.tenantId === tid);
      const name = hit ? hit.companyName || hit.contactUserName || tid : tid;
      return `${name}（${tid === myTenant ? '本租户' : tid}）${n} 把`;
    })
    .filter(Boolean)
    .join(' · ');
  const shared = g.models.length ? `（${g.models.length} 个模型共用）` : '';
  return {
    level,
    total,
    own,
    others,
    enabled: enabledKeys.length,
    text: `${own}${others ? `+${others}` : ''} · ${suffix}`,
    tip: `${total} 把钥匙${shared}：${tenantBreak}——${tip}`
  };
}
/** 详情头角标（当前选中厂商，与并集/只读摘要同一份数据） */
const activeKeyBadge = computed<KeyBadgeInfo | null>(() => {
  const g = activeGroup.value;
  return g ? keyBadgeOf(g) : null;
});
/** 头部角标的提示：钥匙取不到时别再说「还没有配置」 */
const activeKeyBadgeTip = computed(() => {
  if (activeKeyBadge.value?.tip) return activeKeyBadge.value.tip;
  return accessKeysError.value || accessKeysPartial.value ? '钥匙列表暂时取不到' : '该厂商还没有配置任何钥匙';
});
const vendorModels = computed(() => {
  const g = activeGroup.value;
  if (!g) {
    return [];
  }
  const q = modelSearch.value.trim().toLowerCase();
  if (!q) {
    return g.models;
  }
  const providerName = getProviderName(g.provider).toLowerCase();
  return g.models.filter(
    (m) => String(m.modelName || '').toLowerCase().includes(q) || providerName.includes(q) || g.provider.toLowerCase().includes(q)
  );
});
/** 卡片勾选（替代旧表格 selection）：手工维护全量勾选集 */
function toggleModelSel(configId: string | number) {
  const next = [...ids.value];
  const i = next.indexOf(configId);
  if (i >= 0) {
    next.splice(i, 1);
  } else {
    next.push(configId);
  }
  ids.value = next;
}

const resetProbeState = () => {
  modelOptions.value = [];
  balanceInfo.value = undefined;
  speedInfo.value = undefined;
};

const reset = () => {
  form.value = { ...initFormData };
  inlinePriceForm.value = { ...initPriceFormData };
  resetProbeState();
  advancedOpen.value = [];
  accessOpen.value = [];
  capabilityMatched.value = false;
  // N1 回修：模板选择态跟着表单一起清，否则上次「国际站」模板残留会盖掉手动选的厂商/地址
  selectedTemplateId.value = '';
  configFormRef.value?.resetFields();
};

// Q5(2026-10-23)：模板一键带出——厂商/地址/接口格式/默认模型一次到位，变体（国内站/国际站、
// opencode 网关类型）不用手改地址；选完后清空模板态避免与手改值打架
const applyTemplate = (templateId: string) => {
  const tpl = providerTemplates.value.find((t) => t.templateId === templateId);
  if (!tpl) return;
  form.value.provider = tpl.provider;
  form.value.baseUrl = tpl.baseUrl;
  form.value.apiFormat = tpl.apiFormat;
  if (tpl.defaultModel) {
    form.value.modelName = tpl.defaultModel;
  }
  resetProbeState();
  syncInlinePriceForm();
  autoMatchCapability();
};

// 应用厂商预设: 选厂商后自动回填 Base URL + 默认模型名, 重置探测状态并同步官方价格表单
const applyPreset = () => {
  const preset = providerOptions.value.find((item) => item.provider === form.value.provider);
  if (!preset) return;
  form.value.baseUrl = preset.baseUrl;
  form.value.modelName = preset.modelName;
  form.value.apiFormat = preset.apiFormat || 'CHAT_COMPLETIONS';
  selectedTemplateId.value = '';
  resetProbeState();
  syncInlinePriceForm();
  // 批C 回修：模型名是程序赋值不会触发 @change，能力目录匹配必须在这里补挂——
  // 否则「选厂商→默认模型名」路径上下文停留在 initFormData 的 128K 假默认、最大输出不预填
  autoMatchCapability();
};

const handleAdd = async () => {
  reset();
  accessInfo.value = null;
  // 增补批(2026-10-10 用户反馈"历史key不能用"根因)：新增默认预填当前租户——
  // 接入判定要 租户+厂商 双值,租户空着时已配过钥匙的厂商被当"首次配置"要求重填 Key；
  // 超管仍可清空改选其它租户。按预填租户号拉下拉保证回显名正确
  const userStore = useUserStore();
  form.value.tenantId = userStore.tenantId || '';
  await remoteTenantSearch(form.value.tenantId || '');
  await syncInlinePriceForm();
  dialog.visible = true;
  dialog.title = '新增AI模型配置';
};

let originalConfig: AiConfigForm;
const handleUpdate = async (row?: AiConfigVO) => {
  reset();
  accessInfo.value = null;
  await remoteTenantSearch('');
  const configId = row?.configId || ids.value[0];
  const res = await getAiConfig(configId);
  Object.assign(form.value, res.data);
  // 积分定价方式：后端 null=未填，下拉统一用 '' 表示（保存时发送 '' 让后端清空旧积分价）
  form.value.creditPricingMode = res.data?.creditPricingMode || '';
  originalConfig = { ...form.value };
  // 修改时清空 apiKey: 留空表示沿用原密钥，探测按钮会调用已保存密钥的后端接口。
  form.value.apiKey = '';
  // 批B: 显式拉接入状态（租户/厂商与上次弹窗态相同时 watch 不触发）
  await loadAccessState();
  await syncInlinePriceForm();
  // 编辑态 contextWindow 用库中已存值(历史配置可能早于能力目录), 不重新匹配覆盖
  capabilityMatched.value = false;
  // K 批二期：有自定义技术参数/已配价格 → 高级折叠自动展开亮徽标；全默认 → 收起
  advancedOpen.value = countAdvancedCustom(form.value, inlinePriceForm.value) > 0 ? ['advanced'] : [];
  if (!tenantOptions.value.some((item) => item.tenantId === form.value.tenantId)) {
    tenantOptions.value.unshift({
      tenantId: form.value.tenantId,
      companyName: '',
      id: '',
      username: '',
      contactUserName: '',
      contactPhone: '',
      licenseNumber: '',
      address: '',
      domain: '',
      intro: '',
      remark: '',
      packageId: '',
      expireTime: '',
      accountCount: 0,
      status: '0'
    });
  }
  dialog.visible = true;
  dialog.title = '修改AI模型配置';
};

const cancel = () => {
  reset();
  dialog.visible = false;
};

// 构造探测请求: 必须有厂商+BaseURL; 编辑态无明文密钥时返回 undefined (调用方应改走 probeSaved 系列);
// 新增态: 有明文密钥用明文, 无明文但已有厂商接入 → 带 tenantId 让服务端从接入行补钥(批B 同厂加模型不重填钥匙)
const probePayload = (): AiProbeForm | undefined => {
  if (!form.value.provider || !form.value.baseUrl) {
    proxy?.$modal.msgWarning('请先选择厂商并填写 Base URL');
    return undefined;
  }
  if (!form.value.apiKey || form.value.apiKey === '****') {
    if (form.value.configId) {
      return undefined;
    }
    if (accessInfo.value) {
      return {
        provider: form.value.provider,
        baseUrl: form.value.baseUrl,
        apiKey: '',
        tenantId: String(form.value.tenantId || ''),
        modelName: form.value.modelName,
        temperature: form.value.temperature,
        timeoutSeconds: form.value.timeoutSeconds
      };
    }
    proxy?.$modal.msgWarning('请先填写当前明文 API Key');
    return undefined;
  }
  return {
    provider: form.value.provider,
    baseUrl: form.value.baseUrl,
    apiKey: form.value.apiKey,
    tenantId: String(form.value.tenantId || ''),
    modelName: form.value.modelName,
    temperature: form.value.temperature,
    timeoutSeconds: form.value.timeoutSeconds
  };
};

const shouldUseSavedProbe = () => Boolean(form.value.configId && !form.value.apiKey);
const savedProbePayload = (): AiProbeForm => ({
  provider: form.value.provider,
  baseUrl: form.value.baseUrl,
  modelName: form.value.modelName,
  temperature: form.value.temperature,
  timeoutSeconds: form.value.timeoutSeconds
});

const mergeCurrentModelOption = () => {
  if (!form.value.modelName) return;
  if (!modelOptions.value.some((item) => item.modelId === form.value.modelName)) {
    modelOptions.value.unshift({ modelId: form.value.modelName, ownedBy: 'current' });
  }
};

// 探测可用模型列表: 编辑态无明文密钥走 probeSaved(用服务端密钥), 否则用明文 probe; 把当前已填模型也并入下拉保证可选
const handleProbeModels = async () => {
  const data = probePayload();
  if (!data && !shouldUseSavedProbe()) return;
  probeLoading.models = true;
  try {
    const res = shouldUseSavedProbe() ? await probeSavedAiModels(form.value.configId!, savedProbePayload()) : await probeAiModels(data!);
    // 业务批4 Q16-A：获取后免费置顶（sort 稳定，组内保持厂商原序；当前已填模型随后 unshift 保证可见）
    const rows = res.data || [];
    modelOptions.value = rows.slice().sort((a, b) => Number(b.free === true) - Number(a.free === true));
    mergeCurrentModelOption();
    if (!modelOptions.value.length) {
      proxy?.$modal.msgWarning('未获取到模型列表');
      return;
    }
    if (!form.value.modelName) {
      form.value.modelName = modelOptions.value[0].modelId;
      // 业务批3-①(2026-10-12)：程序赋值不触发 @change，能力目录+内联价格表单都要跟着模型名走
      //（三席 P2 回修：原只补 autoMatchCapability，漏了 syncInlinePriceForm——onModelNameChange 两件套全）
      await onModelNameChange();
    }
    proxy?.$modal.msgSuccess(`已获取 ${modelOptions.value.length} 个模型`);
  } finally {
    probeLoading.models = false;
  }
};

const handleProbeBalance = async () => {
  const data = probePayload();
  if (!data && !shouldUseSavedProbe()) return;
  probeLoading.balance = true;
  try {
    const res = shouldUseSavedProbe() ? await probeSavedAiBalance(form.value.configId!, savedProbePayload()) : await probeAiBalance(data!);
    balanceInfo.value = res.data;
  } finally {
    probeLoading.balance = false;
  }
};

const handleProbeSpeed = async () => {
  const data = probePayload();
  if (!data && !shouldUseSavedProbe()) return;
  if (!form.value.modelName) {
    proxy?.$modal.msgWarning('请先选择模型');
    return;
  }
  probeLoading.speed = true;
  try {
    const res = shouldUseSavedProbe() ? await probeSavedAiSpeed(form.value.configId!, savedProbePayload()) : await probeAiSpeed(data!);
    speedInfo.value = res.data;
    if (res.data.success) {
      proxy?.$modal.msgSuccess(`测速成功：${res.data.latencyMs || '-'} ms`);
    }
  } finally {
    probeLoading.speed = false;
  }
};

// 模型配置保存: 校验通过后, 有 configId 走 update 否则 add; apiKey 留空时后端沿用原密钥; 成功后刷新列表
const submitForm = () => {
  configFormRef.value?.validate(async (valid: boolean, invalidFields?: Record<string, unknown>) => {
    if (!valid) {
      // Q3 两块折叠默认收起：出错字段若在折叠区里，自动展开，避免必填错误看不见
      const toOpen = dialogSectionsToOpenOnInvalid(invalidFields);
      if (toOpen.includes('access')) accessOpen.value = Array.from(new Set([...accessOpen.value, 'access']));
      if (toOpen.includes('advanced')) advancedOpen.value = Array.from(new Set([...advancedOpen.value, 'advanced']));
      return;
    }
    buttonLoading.value = true;
    try {
      // 积分定价方式统一发字符串（''=未填），后端据此判定「这次提交要回写积分定价五列」
      const creditPayload = { creditPricingMode: (form.value.creditPricingMode || '') as AiConfigForm['creditPricingMode'] };
      if (form.value.configId) {
        // 批C 回修（dsflash P2-2）：清空走显式信号——后端只认 clearMaxTokens=true 才落 NULL，
        // null 双关会让部分提交调用方静默清列
        await updateAiConfig({ ...form.value, ...creditPayload, clearMaxTokens: form.value.maxTokens == null }, originalConfig);
      } else {
        await addAiConfig({ ...form.value, ...creditPayload });
      }
      proxy?.$modal.msgSuccess('操作成功');
      dialog.visible = false;
      await getList();
    } finally {
      buttonLoading.value = false;
    }
  });
};

const handleDelete = async (row?: AiConfigVO) => {
  // 2026-12-26 Q3-1：删除确认写清模型名 + 厂商名 + 后果，不再把 configId 数字堆给用户；
  // 删最后一个模型时明确「只删除模型，厂商和 N 把钥匙会保留」。
  const targets = row ? [row] : configList.value.filter((r) => ids.value.includes(r.configId));
  if (!targets.length) return;
  const totalModelsByProvider: Record<string, number> = {};
  for (const m of configList.value) {
    totalModelsByProvider[m.provider] = (totalModelsByProvider[m.provider] ?? 0) + 1;
  }
  for (const t of targets) {
    const targetCount = targets.filter((x) => x.provider === t.provider).length;
    totalModelsByProvider[t.provider] = Math.max(totalModelsByProvider[t.provider] ?? 0, targetCount);
  }
  // 有筛选（租户/用途/启停）时当前列表只是子集：按厂商现查一次无筛选总数，
  // 否则会把「筛选后的最后一个」误说成「厂商最后一个模型」
  if (activeFilterCount.value > 0) {
    const providers = [...new Set(targets.map((t) => t.provider))];
    await Promise.all(
      providers.map(async (provider) => {
        try {
          const res: any = await listAiConfig({ pageNum: 1, pageSize: 1, provider });
          const total = Number(res?.total ?? res?.data?.total ?? NaN);
          if (Number.isFinite(total) && total > 0) {
            totalModelsByProvider[provider] = Math.max(total, targets.filter((x) => x.provider === provider).length);
          }
        } catch {
          /* 计数失败退回当前列表口径，不阻断删除 */
        }
      })
    );
  }
  // 钥匙保留数按全部租户算（不受当前租户筛选影响）：筛了租户时缓存不完整，删前现查；取不全时交给文案说明「无法确认」
  const keyRowsForConfirm = await loadKeyRowsForDeleteConfirm();
  const keysUnknown = accessKeysError.value || accessKeysPartial.value || keyRowsForConfirm.unknown;
  const keyCountByProvider: Record<string, number> = {};
  for (const rows of Object.values(keyRowsForConfirm.rows)) {
    for (const k of rows || []) {
      if (k.provider) keyCountByProvider[k.provider] = (keyCountByProvider[k.provider] ?? 0) + 1;
    }
  }
  for (const g of vendorGroups.value) {
    if (keyCountByProvider[g.provider] === undefined) keyCountByProvider[g.provider] = g.keyCount;
  }
  const result = buildDeleteModelsConfirm({
    targets: targets.map((t) => ({
      configId: t.configId,
      modelName: t.modelName,
      provider: t.provider,
      isDefault: t.isDefault
    })),
    providerName: getProviderName,
    totalModelsByProvider,
    keyCountByProvider,
    keysUnknown
  });
  try {
    await confirmDanger(
      h(
        'div',
        { class: 'ai-del-confirm' },
        result.lines.map((line) => h('p', { style: { margin: '4px 0', lineHeight: '1.6' } }, line))
      ),
      result.title
    );
  } catch {
    return;
  }
  const configIds = row ? row.configId : ids.value.slice();
  try {
    await delAiConfig(configIds);
  } catch {
    return;
  }
  proxy?.$modal.msgSuccess(buildDeleteModelsSuccessToast(result, targets.length));
  ids.value = [];
  await getList();
};

// 连通性测试: 调 testAiConfig 用服务端已存密钥发一次真实请求, 返回延迟/错误信息
const handleTest = async (row: AiConfigVO) => {
  const res = await testAiConfig(row.configId);
  if (res.data.success) {
    proxy?.$modal.msgSuccess(res.data.latencyMs ? `连通成功：${res.data.latencyMs} ms` : res.data.message || '连通测试成功');
  } else {
    proxy?.$modal.msgError(res.data.message || '连通测试失败');
  }
  // Q2-A：手动体检与 04:00 巡检写同一张表——测完立刻回刷徽标，不让页面停在旧结论
  void loadPatrolHealth();
};

onMounted(() => {
  // 同步段：标志+监听先行（防 async 续跑竞态复活定时器/监听泄漏）
  pageActive = true;
  stoppedByAuth = false;
  document.addEventListener('visibilitychange', onVisibilityChange);
  void (async () => {
    try {
      if (!deployStore.loaded) await deployStore.fetch();
      await loadProviders();
      await remoteTenantSearch('');
      await getList();
      loadUsageSummary();
      // 深扫回修(glm53 P2-1): ?tab=prices/keys 深链直达时初始页签不走 watch(非 immediate),
      // 挂载链尾按当前页签补载, 否则落地空表需手动切页签再切回
      void ensureTabData(activeTab.value);
    } catch (e) {
      console.warn('[ai-config] 初始化加载失败(轮询仍会尝试):', e);
    }
    startIfVisible();
  })();
});
// keep-alive cache: 切回只刷列表(providers/tenant 字典不需重载)
onActivated(() => {
  pageActive = true;
  stoppedByAuth = false;
  void (async () => {
    try {
      await getList();
    } catch (e) {
      console.warn('[ai-config] 激活刷新失败(轮询仍会尝试):', e);
    }
    startIfVisible();
  })();
});
onDeactivated(() => {
  pageActive = false;
  stopBalancePolling();
});
onUnmounted(() => {
  pageActive = false;
  stopBalancePolling();
  document.removeEventListener('visibilitychange', onVisibilityChange);
});
</script>

<style scoped lang="scss">
/* ===== K 批二期：当前生效模型卡 ===== */
/* ===== 批5(Q7/Q11): 三页签 → 批1015c Q1 两页签（默认模型页签撤下, 样式族随删） ===== */
/* ===== 业务反馈批1015b Q5：钥匙管理页签 ===== */
.keys-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}
.keys-summary {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  flex: 1;
  min-width: 200px;
}
/* 搜索服务小节头（额度三级管控批 Q16=1 补样式）。
   加这一节时只写了模板没写样式，结果是「标题 + 70 字说明 + 按钮」全挤在一行流里：
   按钮掉到说明下方、x 贴着最左边、90×20 的 link 尺寸，看着像那句话的续行，入口找不到。
   照 keys-toolbar 同款：说明吃掉剩余宽度并折行，按钮靠右、与「新增钥匙」同为主按钮尺寸。 */
.search-sec-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}
/* 多把钥匙批 390 实测：标题「联网搜索」被说明文字挤到左边换行、按钮掉到第三行。
   窄屏让标题与按钮各占一行、说明折在中间，比三件挤两行好读。 */
@media (max-width: 768px) {
  .search-sec-head > b {
    flex: 1 0 100%;
  }
  .search-sec-note {
    flex: 1 0 100%;
    min-width: 0;
  }
  .search-sec-head .el-button {
    flex: 0 0 auto;
  }
}
.search-sec-head > b {
  font-size: 14px;
  white-space: nowrap;
}
.search-sec-note {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  flex: 1;
  min-width: 240px;
}
.search-sec-head .el-button {
  flex: none;
}
/* 多把钥匙后列变多（名称/密钥/余额/状态/最近/操作），390 下塞不进。
   让表格自身横向可滑，而不是把列压扁或裁掉（与拍板板流程图同口径）。 */
.search-tblwrap {
  overflow-x: auto;
  -webkit-overflow-scrolling: touch;
}
@media (max-width: 768px) {
  .search-tblwrap .el-table {
    min-width: 860px;
  }
}

.keys-toolbar-actions {
  display: flex;
  gap: 8px;
}
.keys-name {
  font-weight: 600;
  margin-right: 6px;
}
.keys-mask {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.keys-muted {
  color: var(--el-text-color-placeholder);
}
.keys-zero {
  color: var(--el-color-danger);
  font-weight: 600;
}
.keys-fail {
  color: var(--el-color-danger);
}
.keys-footnote {
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.ai-key-drawer :deep(.el-drawer__footer) {
  text-align: right;
}
.ai-config-tabs :deep(.el-tabs__header) {
  margin-bottom: 14px;
}
.ai-config-tabs :deep(.el-tabs__item) {
  font-size: 14px;
}
/* 多把钥匙批（2026-11-27 补）：页签凑到五个后，390 下「联网搜索」被挤出可视区——
   实测只露出半个「联」字，用户看不出这是可点的第五个页签（1440 正常，所以首轮 390
   截图只断言了按钮位置，漏了页签本身是否完整可见）。
   EP 的 nav-wrap 自带横向滚动，但手机不显示滚动条、也没有「右边还有」的暗示。
   做法：右侧加渐隐遮罩当暗示，并给 nav 补右侧内边距，让最后一个页签能完整滚进来。 */
.ai-config-tabs :deep(.el-tabs__nav-scroll) {
  mask-image: linear-gradient(to right, #000 calc(100% - 28px), transparent 100%);
  -webkit-mask-image: linear-gradient(to right, #000 calc(100% - 28px), transparent 100%);
}
.ai-config-tabs :deep(.el-tabs__nav) {
  /* 留出遮罩宽度，否则最后一个页签永远被遮住一角 */
  padding-right: 28px;
}
/* 桌面放得下五个页签，遮罩反而会切掉「识别域名」的边——够宽就撤掉 */
@media (min-width: 768px) {
  .ai-config-tabs :deep(.el-tabs__nav-scroll) {
    mask-image: none;
    -webkit-mask-image: none;
  }
  .ai-config-tabs :deep(.el-tabs__nav) {
    padding-right: 0;
  }
}
/* 批1015c Q1 撤「默认模型」页签：defaults-guide/default-group/default-current/
   default-switch/default-empty/assistant-default-card 样式族随模板一并下线 */
.star-btn {
  padding: 2px 4px;
}
.star-btn.is-starred {
  color: var(--el-color-warning);
  font-size: 13px;
  line-height: 1;
}
.price-unit {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.price-free {
  color: var(--el-color-success);
  font-weight: 600;
}
.hint-info {
  vertical-align: -2px;
  margin-right: 2px;
  color: var(--el-color-primary);
}
.ai-config-adv__info {
  margin-left: 6px;
  color: var(--el-text-color-secondary);
}
.price-toolbar-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-left: 8px;
}

.usage-caller-title {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-bottom: 6px;
}
.usage-caller-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.usage-caller-empty {
  font-size: 13px;
  color: var(--el-text-color-placeholder);
}

/* ===== 2026-12-26 拍板 Q2-1：页头一行 / 指标细带 / 搜索 + 筛选 ===== */
.ai-config-page :deep(.dcs-ops-header) {
  margin-bottom: 10px;
}
.ai-config-page :deep(.dcs-ops-header__intro) {
  padding: 0 2px;
}
.ai-config-page :deep(.dcs-ops-header__title-row) {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.ai-config-page :deep(.dcs-ops-header__title) {
  font-size: var(--dcs-font-2xl);
}
.ai-config-page :deep(.dcs-ops-header__subtitle:empty) {
  display: none;
}
.metric-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  margin-bottom: 8px;
  padding: 0 2px;
  background: var(--app-surface);
  border: 1px solid var(--app-border);
  border-radius: var(--app-control-radius);
}
.metric-strip__item {
  display: flex;
  align-items: baseline;
  gap: 6px;
  flex: 1 1 auto;
  min-width: 0;
  padding: 6px 12px;
  border-left: 1px solid var(--app-rule);
}
.metric-strip__item:first-child {
  border-left: 0;
}
.metric-strip__label {
  font-size: var(--dcs-font-sm);
  color: var(--app-faint);
  white-space: nowrap;
}
.metric-strip__value {
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
}
.vc-filterbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.vc-search {
  width: 260px;
  max-width: 100%;
}
.vc-filter-btn {
  flex: none;
}
.vc-filter-badge {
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
.vc-filter-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.vc-filter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 12px;
}
.vc-filter-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-secondary);
}
.vc-filter-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
.vc-filter-tags {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.vc-filter-tag {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-secondary);
}
.page-foot-hint {
  margin: 12px 2px 0;
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}
.page-foot-link {
  color: var(--app-link, var(--el-color-primary));
  text-decoration: none;
  &:hover {
    text-decoration: underline;
  }
}
@media (max-width: 640px) {
  .vc-filter-grid {
    grid-template-columns: 1fr;
  }
}

/* ===== R1(2026-10-10 拍板A) 厂商中心 ===== */
.vendor-center {
  display: flex;
  gap: 14px;
  align-items: stretch;
  min-width: 0;
}

/* 左栏：厂商导航（真厂标为页面唯一彩色点，其余走 EP 灰阶） */
.vc-nav {
  width: 296px;
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 4px;
  background: var(--app-surface);
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
  padding: 12px;
}
.vc-nav-mobile {
  display: none;
}
.vc-nav-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.vc-nav-error {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px 6px;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-secondary);
}
.vc-nav-head {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 2px 4px 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  .vc-nav-count {
    font-size: 12px;
    font-weight: 400;
    color: var(--el-text-color-secondary);
  }
}
.vc-nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border-radius: var(--app-control-radius);
  border: 1px solid transparent;
  cursor: pointer;
  transition: background-color 0.15s;
  &:hover {
    background: var(--app-raised);
  }
  &.is-active {
    background: var(--app-active);
    border-color: var(--app-control);
    .vc-nav-name {
      color: var(--app-text);
      font-weight: 600;
    }
  }
}
.vc-nav-main {
  flex: 1;
  min-width: 0;
}
.vc-nav-name {
  font-size: 14px;
  color: var(--el-text-color-regular);
  white-space: normal;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.vc-nav-meta {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-top: 1px;
  white-space: nowrap;
}
.vc-star {
  font-size: 16px;
  color: var(--el-color-warning);
  flex: none;
}
/* 业务批7 Q6：默认★槽位 chip——替换单颗裸★，多槽位多 chip（对话/向量 × 平台/租户） */
/* 业务批(1015) Q1 拆星：chip 样式随模板移除 */
/* 8+=B：钥匙健康角标——形态统一走 .ui-pill，类内只保留 nav 行的不可压缩 */
.vc-key-chip {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 2px;
}
.vc-key-icon {
  font-size: var(--dcs-font-xs);
  line-height: 1;
}
.vc-danger-item {
  color: var(--el-color-danger) !important;
}
/* 业务批(1015) Q1 拆星：.vc-star-chip/.vc-default-tag 随主页面星标一起移除 */
.vc-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
  background: var(--app-faint);
}
.vc-nav-status {
  margin-top: 1px;
  font-size: var(--dcs-font-xs);
  color: var(--app-faint);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.vc-nav-add-wrap {
  margin-top: 8px;
}
.vc-nav-add {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 8px 0;
  border: 1px dashed var(--app-control);
  border-radius: var(--app-control-radius);
  color: var(--app-muted);
  font-size: 13px;
  cursor: pointer;
  transition: background-color 0.15s;
  &:hover {
    background: var(--app-raised);
  }
}

/* 右栏：厂商详情 */
.vc-detail {
  flex: 1;
  min-width: 0;
  background: var(--app-surface);
  border: 1px solid var(--app-border);
  border-radius: var(--app-card-radius);
  padding: 16px 18px 18px;
}
.vc-head {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--app-rule);
}
.vc-head-top {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.vc-head-main {
  flex: 1;
  min-width: 0;
}
.vc-head-name {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 17px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.vc-head-url {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-top: 3px;
  word-break: break-all;
}
.vc-head-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
/* 厂商级余额（增补批）：一处显示替代逐卡重复 */
.vc-head-balance {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  flex-wrap: wrap;
}
.vc-bal-label {
  color: var(--el-text-color-secondary);
}
.vc-balance {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-weight: 500;
  white-space: nowrap;
  &.bal-success {
    color: var(--el-color-success);
  }
  &.bal-warning {
    color: var(--el-color-warning);
  }
}
.vc-head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
  flex-wrap: wrap;
}
/* Q2-1：只读钥匙摘要（模型配置页签不再内联编辑卡） */
.vc-keys-ro {
  margin-top: 10px;
  padding: 8px 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-control-radius);
  background: var(--app-raised);
}
.vc-keys-ro-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--dcs-font-base);
  color: var(--el-text-color-primary);
  b {
    font-size: var(--dcs-font-lg);
  }
}
.vc-keys-ro-muted {
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-secondary);
}
.vc-keys-ro-summary {
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-secondary);
}
.vc-keys-ro-go {
  margin-left: auto;
}
.vc-keys-ro-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 6px;
}
.vc-keys-ro-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-regular);
}
.vc-keys-ro-name {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  font-weight: 500;
  word-break: break-all;
}
.vc-keys-ro-probe {
  color: var(--el-text-color-secondary);
  &.is-bad {
    color: var(--el-color-danger);
  }
}
.vc-keys-ro-bal {
  margin-left: auto;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}
/* Q3-1：0 模型有钥匙厂商的空态 */
.vc-empty-vendor {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  padding: 20px 16px;
  text-align: center;
  border: 1px dashed var(--app-control);
  border-radius: var(--app-control-radius);
}
.vc-empty-title {
  margin: 0;
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.vc-empty-desc {
  margin: 0;
  font-size: var(--dcs-font-base);
  color: var(--el-text-color-secondary);
}
.vc-empty-actions {
  display: flex;
  justify-content: center;
  gap: 8px;
  flex-wrap: wrap;
}
.vc-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 0 10px;
  flex-wrap: wrap;
}
.vc-toolbar-right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}
.vc-sel-count {
  font-size: 13px;
  color: var(--app-muted);
}
.vc-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

/* 模型卡行 */
.vc-models {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.vc-model {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-control-radius);
  background: var(--app-surface);
  transition: border-color 0.15s;
  &:hover {
    border-color: var(--app-control);
  }
  &.is-off .vc-model-title {
    color: var(--el-text-color-secondary);
  }
  /* 业务批(1015) Q1 拆星：默认行金底随主页面星标一起移除（默认标识只在「默认模型」页签） */
}
.vc-check {
  flex: none;
  height: auto;
}
/* 业务批(1015) Q1 拆星：.vc-star-btn 样式随模板移除 */
.vc-model-main {
  flex: 1;
  min-width: 0;
}
.vc-model-name {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.vc-model-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--el-text-color-regular);
  word-break: break-all;
}
.vc-model-meta {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-top: 3px;
}
/* 视觉席窄屏批注：时间戳整段不拆行，防「更新/于」被断在两行 */
.vc-updated {
  white-space: nowrap;
}
.vc-model-side {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
  flex-wrap: wrap;
  justify-content: flex-end;
}
.vc-price {
  font-size: 13px;
  font-weight: 600;
  color: var(--app-text);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.vc-rate {
  min-width: 3.2em;
  font-size: 12px;
  font-weight: 600;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  text-align: right;
}
/* 缺价横线加浅底小标签，避免被读成价格与「参数」之间的分隔符 */
.vc-rate.is-missing {
  padding: 0 5px;
  line-height: 18px;
  color: var(--el-text-color-placeholder);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px;
}
.vc-head-rate {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  flex-wrap: wrap;
}
.vc-rate-tip {
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}
.vc-param {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  border-bottom: 1px dashed var(--el-border-color);
  cursor: help;
}
.vc-model-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
  flex-wrap: wrap;
}

/* 窄屏：左栏退化成厂商下拉（+ 新增厂商），卡片列表/头部换行堆叠，不横向溢出 */
@media (max-width: 992px) {
  .vendor-center {
    flex-direction: column;
  }
  .vc-nav {
    width: 100%;
    flex-direction: column;
    align-items: stretch;
    overflow: visible;
  }
  .vc-nav-mobile {
    display: flex;
    align-items: center;
    gap: 8px;
    width: 100%;
    min-width: 0;
  }
  .vc-vendor-select {
    flex: 1;
    min-width: 0;
  }
  .vc-nav-head,
  .vc-nav-list,
  .vc-nav-add-wrap {
    display: none;
  }
  .vc-head-top {
    flex-wrap: wrap;
    align-items: flex-start;
  }
  .vc-head-main {
    flex: 1 1 200px;
    min-width: 0;
  }
  .vc-head-actions {
    width: 100%;
    flex-wrap: wrap;
  }
  .vc-keys-ro-go {
    margin-left: 0;
  }
  .vc-model {
    flex-wrap: wrap;
    .vc-model-main {
      flex: 1 1 auto;
    }
  }
  .vc-model-actions {
    margin-left: auto;
  }
}

/* 表格参数列：上下文值为主面，悬浮看全部推理参数 */
.param-cell {
  color: var(--el-text-color-regular);
}
.param-grid {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 6px 12px;
  font-size: 13px;
  span {
    color: var(--el-text-color-secondary);
  }
  b {
    font-weight: 600;
    color: var(--el-text-color-primary);
    text-align: right;
  }
}

/* ===== K 批二期：高级折叠（照文件检测已验收模式） ===== */
.ai-config-adv {
  border-top: 1px dashed var(--el-border-color-lighter);
  border-bottom: none;
  margin-top: 4px;

  &__title {
    font-size: 13px;
    color: var(--el-text-color-primary);
    font-weight: 600;
    flex: none;
  }

  &__summary {
    flex: 1;
    min-width: 0;
    margin-left: 10px;
    font-size: var(--dcs-font-xs);
    color: var(--el-text-color-secondary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__badge {
    margin-left: 10px;
    flex: none;
  }

  :deep(.el-collapse-item__header) {
    background: transparent;
    border-bottom: none;
    height: 40px;
    line-height: 40px;
  }

  :deep(.el-collapse-item__title) {
    display: flex;
    align-items: center;
    min-width: 0;
    overflow: hidden;
  }

  :deep(.el-collapse-item__wrap) {
    background: transparent;
    border-bottom: none;
  }

  :deep(.el-collapse-item__content) {
    padding-bottom: 4px;
  }
}

.probe-message {
  display: inline-block;
  max-width: 640px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.fee-cell {
  margin-top: 3px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.price-toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}

/* 375：表格在容器内横滚（父链逐级 min-width:0），不让整页横向溢出 */
.dcs-ops-page {
  min-width: 0;
}
.dcs-ops-page :deep(.el-tabs__content),
.dcs-ops-page :deep(.el-tab-pane) {
  min-width: 0;
}
.price-table-wrap,
.keys-table-wrap {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  /* 2026-10-27 拍板 Q5=丙：内容区底色改成灰画布后，这两张「透明表头 + 白行」的表格
     直接铺在灰底上会被看成表格被切掉一截；给它们一张自己的纸面，表头与表身同底色 */
  background: var(--app-surface);
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
}
/* 只覆盖 EP 表格 CSS 变量，不重写组件（契约 §2.5） */
.price-table-wrap :deep(.el-table),
.keys-table-wrap :deep(.el-table) {
  --el-table-header-bg-color: transparent;
  --el-table-tr-bg-color: var(--app-surface);
  --el-table-row-hover-bg-color: var(--app-raised);
  --el-table-header-text-color: var(--app-faint);
  --el-table-text-color: var(--app-muted);
}
.price-table-wrap :deep(.el-table) {
  /* 列宽之和：外层容器一处横滚，避免与 el-table 内部滚动条叠加 */
  min-width: 1138px;
}
.keys-table-wrap :deep(.el-table) {
  min-width: 1000px;
}

.ai-config-table {
  :deep(.nowrap-column .cell) {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  :deep(.el-table-fixed-column--right) {
    background: var(--app-surface) !important;
  }

  :deep(.row-active .el-table-fixed-column--right) {
    background: var(--app-raised) !important;
  }
}

:global(.ai-config-dialog .el-dialog__body) {
  max-height: calc(100vh - 180px);
  overflow-y: auto;
  padding-top: 12px;
}
:global(.ai-config-dialog .el-form-item__content) {
  min-width: 0;
}
:global(.ai-config-dialog .el-select) {
  min-width: 0;
}
:global(.ai-config-dialog .el-select__selected-item) {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 2026-12-09 Q3-1：厂商整厂删除确认框（破坏性句式照 ZCode，影响面/守卫为本仓新增） */
.vendor-del-dialog {
  .vd-head {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 15px;
    font-weight: 600;
    color: var(--dcs-text-primary);
  }
  .vd-warn {
    flex: none;
    width: 18px;
    height: 18px;
    border-radius: var(--el-border-radius-circle);
    background: var(--el-color-danger-light-9);
    color: var(--el-color-danger);
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 12px;
    font-weight: 700;
  }
  .vd-lead {
    margin: 0 0 10px;
    font-size: 13px;
    line-height: 1.7;
    color: var(--dcs-text-regular);
  }
  .vd-tenant {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 10px;
    font-size: 13px;
    color: var(--dcs-text-secondary);
  }
  .vd-tenant-label {
    flex: none;
  }
  .vd-impact {
    padding: 8px 10px;
    border-radius: 8px;
    background: var(--el-fill-color-light);
    font-size: 12px;
    line-height: 1.8;
    color: var(--dcs-text-regular);
  }
  .vd-note {
    margin-top: 4px;
    color: var(--dcs-text-placeholder);
  }
  .vd-keep {
    color: var(--dcs-text-placeholder);
  }
  .vd-block {
    margin-top: 10px;
    padding: 8px 10px;
    border: 1px solid var(--el-color-danger-light-7);
    border-radius: 8px;
    background: var(--el-color-danger-light-9);
    font-size: 12px;
    line-height: 1.7;
    color: var(--el-color-danger);
  }
}

/* 分区标题：用 el-divider 做轻量分组，统一呼吸节奏 */
.section-title {
  :deep(.el-divider__text) {
    font-size: 14px;
    font-weight: 600;
    color: var(--el-text-color-primary);
  }
}

.config-section-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 14px;
}

.config-section-card,
.official-price-panel {
  padding: 14px 14px 4px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--app-card-radius);
  background: var(--el-fill-color-extra-light);
}

.section-card-title,
.official-price-title {
  margin-bottom: 12px;
  color: var(--el-text-color-primary);
  font-size: 14px;
  font-weight: 600;
}

.official-price-panel {
  margin-top: 14px;
  padding-bottom: 14px;
}

.official-price-head,
.official-price-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.official-price-head {
  margin-bottom: 10px;
}

.official-price-desc,
.official-price-actions {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.official-price-actions {
  margin-top: 4px;
}

/* 数值参数行下方的单位/取值范围提示，让标签更短、对齐更整齐 */
.field-hint {
  flex: 0 0 100%;
  width: 100%;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
  margin-top: 4px;
}
.credit-free-hint {
  padding-bottom: 10px;
}

/* Q5：接入模板下拉行（名称 + 格式徽标） */
.tpl-opt-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.tpl-opt-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* Q5：实际请求地址预览条——等宽字体、可横向滚动，窄屏不撑破弹窗 */
.api-path-preview {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin: -4px 0 12px 110px;
  padding: 6px 10px;
  border-radius: var(--app-control-radius);
  background: var(--el-fill-color-lighter);
  border: 1px dashed var(--el-border-color);

  code {
    font-family: var(--el-font-family-mono, monospace);
    font-size: 12px;
    color: var(--el-color-primary);
    word-break: break-all;
  }
}
.api-path-preview--drawer {
  margin: 6px 0 0;
}
.api-path-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  flex: none;
}
/* 2026-11-01 Q5 回归席 P2：footer 里这行字段说明被按钮挤成 284px 三行，给它占满左侧剩余宽度 */
.el-dialog__footer .import-foot-hint {
  flex: 1;
  min-width: 0;
  margin-right: auto;
  text-align: left;
  line-height: 1.5;
}

.import-foot-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
@media (max-width: 640px) {
  .api-path-preview {
    margin-left: 0;
  }
}

/* 业务批4 Q16-A：模型下拉免费行的「名称+FREE 徽章」行布局 */
.probe-opt-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;

  .probe-opt-name {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

/* 业务批4 Q17-A：体检拆分按钮组（主键+箭头视觉合一，模仿 split-button 形态） */
.hc-split {
  display: inline-flex;
  margin-right: 12px;

  .hc-main {
    border-right: none;
    border-top-right-radius: 0;
    border-bottom-right-radius: 0;
  }
  .hc-caret {
    border-top-left-radius: 0;
    border-bottom-left-radius: 0;
    padding-left: 6px;
    padding-right: 6px;
  }
}

/* 批C C1：最大输出预设 chips（4K/16K/64K/128K 快捷档）；回修（视觉席）：当前值档位加粗+下划线，
   用户能一眼看出值对应哪一档（chips 本身同色，不加态无区分） */
.max-tokens-chips {
  display: flex;
  gap: 2px;
  margin-top: 4px;

  :deep(.el-button + .el-button) {
    margin-left: 0;
  }

  :deep(.el-button.chip-on) {
    font-weight: 600;
    text-decoration: underline;
    text-underline-offset: 3px;
  }
}

/* 探测按钮独立成组：左缩进对齐表单输入框，按钮按内容宽度排布 */
.probe-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding-left: 110px;

  .probe-label {
    font-size: 13px;
    font-weight: 600;
    color: var(--el-text-color-primary);
  }

  .probe-tip {
    font-size: 12px;
    color: var(--el-text-color-secondary);
  }
}

.model-name-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;

  .model-name-select {
    flex: 1;
    min-width: 0;
  }
}

.api-key-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.api-key-help {
  font-size: 14px;
  color: var(--el-color-primary);
  cursor: help;
}

.keys-switch-wrap {
  display: inline-flex;
  align-items: center;
}

:global(.el-message-box .ai-confirm-cancel:focus-visible) {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}
:global(.el-message-box .ai-confirm-danger.is-plain) {
  color: var(--el-color-danger);
  border-color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}

.probe-result {
  margin-top: 14px;
}

@media (max-width: 992px) {
  .config-section-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .probe-actions {
    padding-left: 0;
  }

  .official-price-head,
  .official-price-actions {
    align-items: flex-start;
    flex-direction: column;
  }
}

/* 厂商视觉: 缩写徽章 + 颜色区分(color-not-only 规则, 色彩+文字双通道) */
.provider-cell {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}
/* 批B 厂商分组组头：接入状态 tag + 管理钥匙入口（挂在跨行合并的厂商格内） */
.provider-access-line {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  margin-top: 4px;
}
/* 批B 模型弹窗「由厂商接入统一提供」形态 */
.access-provided {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.access-provided .access-mask {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  font-family: monospace;
}
/* 批1015c Q1 撤「默认模型」页签：provider-badge/badge-* 徽章族（配合已删的
   PROVIDER_SHORT）随模板一并下线——厂商标识统一走 ProviderLogo 组件 */
.provider-name {
  font-size: 13px;
  color: var(--app-text);
}

/* 状态指示灯: 圆点+文字(state-clarity 规则) */
.status-cell {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 13px;
}
.status-dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
}
.dot-on {
  background: var(--dcs-color-success);
}
.dot-off {
  background: var(--app-faint);
}

/* API Key 设置状态图标 */
.key-set {
  color: var(--dcs-color-success);
  font-size: 16px;
}
.key-unset {
  color: var(--dcs-color-danger);
  font-size: 16px;
}

/* ===== 钥匙池卡片行（2026-10-15 视觉批：表格改卡片，对齐模型卡语言；EP 标准色板） ===== */
.kp-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.kp-count {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.kp-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.kp-row {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 16px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
  transition: border-color 0.2s ease;

  &:hover {
    border-color: var(--app-control);
  }
  &.is-off {
    background: var(--app-raised);

    .kp-label {
      color: var(--el-text-color-secondary);
    }
  }
}
.kp-main {
  flex: 1;
  min-width: 0;
}
.kp-title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.kp-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--app-faint);

  &.on {
    background: var(--dcs-color-success);
  }
}
.kp-label {
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kp-sub {
  margin-top: 3px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.kp-key {
  font-family: var(--el-font-family-mono, 'JetBrains Mono', Consolas, monospace);
  font-size: 12px;
  color: var(--el-text-color-regular);
}
.kp-sep {
  color: var(--app-rule);
}
.kp-balance {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  min-width: 150px;
}
.kp-amount {
  font-size: 16px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  font-variant-numeric: tabular-nums;

  &.muted {
    color: var(--el-text-color-placeholder);
    font-size: 14px;
  }
  &.zero {
    color: var(--el-color-danger);
  }
}
.kp-note {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.kp-note.fail {
  color: var(--el-color-danger);
}
.kp-actions {
  flex: none;
  display: flex;
  align-items: center;
  gap: 4px;
  padding-left: 12px;
  border-left: 1px solid var(--app-rule);
}
.kp-foot {
  margin-top: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>

<style lang="scss">
/* 活跃行高亮(CC Switch: 当前活跃配置视觉突出) */
.el-table .row-active {
  background-color: var(--app-raised) !important;
  td {
    border-left: 1px solid var(--app-rule);
  }
}
</style>
