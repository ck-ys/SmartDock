<template>
  <div class="ag-pane">
    <!-- 读取失败：红提示条 + 重试；已加载的内容保留，不假报空 -->
    <div v-if="hasListError" class="ag-tip ag-tip-error" role="alert">
      <IconSpan name="info" :size="14" />
      <span class="ag-tip-tx">{{ ADMIN_AGENTS_COPY.errorText }}</span>
      <button type="button" class="ag-tip-retry" :disabled="loadingAny" @click="retryAll">
        {{ loadingAny ? '重试中…' : '重试' }}
      </button>
    </div>

    <!-- 只读态：有 config 可见门、无写权限 -->
    <div v-if="readOnly" class="ag-tip ag-tip-warn" role="status">
      <IconSpan name="eye" :size="14" />
      <span class="ag-tip-tx">{{ ADMIN_AGENTS_COPY.readonlyTip }}</span>
    </div>

    <!-- 正常态顶部说明 -->
    <div v-if="!readOnly && !hasListError" class="ag-tip ag-tip-info" role="status">
      <IconSpan name="info" :size="14" />
      <span class="ag-tip-tx">{{ ADMIN_AGENTS_COPY.topTip }}</span>
    </div>

    <!-- ============ 子智能体（轻治理：模型 / 推理档 / 启用） ============ -->
    <SectionCard
      v-if="subagentsLoaded || subagentsLoading || subagents.length > 0"
      :title="ADMIN_AGENTS_COPY.subagentTitle"
      :note="subagentsLoading && !subagentsLoaded ? ADMIN_AGENTS_COPY.loadingText : ADMIN_AGENTS_COPY.subagentNote"
    >
      <div v-if="subagentsLoading && !subagentsLoaded" class="ag-skeleton" aria-label="正在读取子智能体">
        <div v-for="i in 3" :key="'ag-sk-s-' + i" class="ag-skeleton-row">
          <span class="ag-sk-avatar" />
          <span class="ag-sk-line" />
          <span class="ag-sk-line short" />
        </div>
      </div>

      <div v-else-if="subagentsLoaded && subagents.length === 0" class="ag-empty">
        <b>{{ ADMIN_AGENTS_COPY.subagentEmptyTitle }}</b>
        <p>{{ ADMIN_AGENTS_COPY.subagentEmptyText }}</p>
      </div>

      <template v-else>
        <div class="ag-table-wrap">
          <table class="ag-table ag-table-subagents">
            <thead>
              <tr>
                <th>名称</th>
                <th>工具范围</th>
                <th>模型</th>
                <th>推理档</th>
                <th>{{ canEditSubagents ? '启用' : '状态' }}</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="row in subagents" :key="rowKey(row)">
                <tr>
                  <td class="ag-cell-name" data-label="名称">
                    <div class="ag-name-cell">
                      <span class="ag-sub-avatar" :style="{ background: safeSubagentColor(row.color) }" aria-hidden="true">
                        {{ subagentInitial(row.name) }}
                      </span>
                      <span class="ag-sub-name-wrap">
                        <b class="ag-name">{{ row.name }}</b>
                        <span class="ag-sub-origin">{{ row.builtin ? '内置' : '自定义' }}</span>
                      </span>
                    </div>
                  </td>
                  <td data-label="工具范围">{{ toolSummaryLabel(row) }}</td>
                  <td data-label="模型">
                    <template v-if="canEditSubagents">
                      <select
                        class="ag-select ag-model-select"
                        :value="displayModelValue(row)"
                        :disabled="rowBusy[rowKey(row)] === true"
                        :aria-label="`${row.name} 模型`"
                        @change="onModelChange(row, $event)"
                      >
                        <option value="">继承默认</option>
                        <option v-for="m in modelOptions" :key="String(m.configId)" :value="String(m.configId)">
                          {{ subagentModelDisplayLabel(m) }}
                        </option>
                        <option v-if="unlistedSubagentModel(row, modelOptions)" :value="String(row.modelConfigId)">
                          {{ subagentRowModelLabel(row, []) }}
                        </option>
                      </select>
                    </template>
                    <span v-else>{{ subagentRowModelLabel(row, modelOptions) }}</span>
                  </td>
                  <td data-label="推理档">
                    <template v-if="canEditSubagents">
                      <select
                        class="ag-select ag-tier-select"
                        :value="displayTierValue(row)"
                        :disabled="rowBusy[rowKey(row)] === true"
                        :aria-label="`${row.name} 推理档`"
                        @change="onTierChange(row, $event)"
                      >
                        <option value="">继承默认</option>
                        <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
                      </select>
                    </template>
                    <span v-else>{{ thinkTierLabel(displayTierValue(row)) }}</span>
                  </td>
                  <td :data-label="canEditSubagents ? '启用' : '状态'">
                    <template v-if="canEditSubagents">
                      <button
                        type="button"
                        class="ag-switch"
                        role="switch"
                        :aria-checked="displayEnabled(row) ? 'true' : 'false'"
                        :aria-label="`启用 ${row.name}`"
                        :disabled="rowBusy[rowKey(row)] === true"
                        @click="onToggleSubagent(row)"
                      >
                        <span class="ag-knob"></span>
                        <span class="ag-sr">{{ subagentEnabledText(displayEnabled(row)) }}</span>
                      </button>
                    </template>
                    <StatusPill
                      v-else
                      :tone="subagentEnabledTone(displayEnabled(row))"
                      :text="subagentEnabledText(displayEnabled(row))"
                    />
                  </td>
                  <td class="ag-cell-actions" data-label="操作">
                    <div class="ag-actions">
                      <button type="button" class="ag-link" @click="goSubagentsWorkbench">
                        {{ canEditSubagents ? '去工作台改全部字段 →' : '去工作台查看 →' }}
                      </button>
                    </div>
                  </td>
                </tr>
                <tr v-if="rowErrors[rowKey(row)]" class="ag-error-row">
                  <td colspan="6">
                    <p class="ag-row-error" role="alert">{{ rowErrors[rowKey(row)] }}</p>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
          <p v-if="errorOptions" class="ag-options-note">{{ errorOptions }}</p>
          <p v-if="canEditSubagents && subagentsLoaded && subagents.length > 0" class="ag-foot-note">
            {{ ADMIN_AGENTS_COPY.subagentFooter }}
          </p>
        </div>
      </template>
    </SectionCard>

    <!-- ============ 专家（筛选 + 归属 + 治理操作） ============ -->
    <SectionCard
      v-if="expertsLoaded || expertsLoading || experts.length > 0"
      :title="ADMIN_AGENTS_COPY.expertTitle"
      :note="expertsLoading && !expertsLoaded ? ADMIN_AGENTS_COPY.loadingText : ADMIN_AGENTS_COPY.expertNote"
    >
      <template #actions>
        <div v-if="!(expertsLoading && !expertsLoaded)" class="ag-filters" role="group" aria-label="专家状态筛选">
          <button
            v-for="f in filterItems"
            :key="f.key"
            type="button"
            class="ag-filter"
            :class="{ on: expertFilter === f.key }"
            :aria-pressed="expertFilter === f.key ? 'true' : 'false'"
            @click="expertFilter = f.key"
          >
            {{ f.label }} {{ f.count }}
          </button>
        </div>
      </template>

      <div v-if="expertsLoading && !expertsLoaded" class="ag-skeleton" aria-label="正在读取专家">
        <div v-for="i in 4" :key="'ag-sk-e-' + i" class="ag-skeleton-row">
          <span class="ag-sk-avatar" />
          <span class="ag-sk-line" />
          <span class="ag-sk-line short" />
        </div>
      </div>

      <div v-else-if="expertsLoaded && experts.length === 0" class="ag-empty">
        <b>{{ ADMIN_AGENTS_COPY.expertEmptyTitle }}</b>
        <p>{{ ADMIN_AGENTS_COPY.expertEmptyText }}</p>
      </div>

      <template v-else>
        <div v-if="filteredExperts.length === 0" class="ag-empty ag-empty-sm">{{ ADMIN_AGENTS_COPY.filterEmpty }}</div>

        <div v-else class="ag-table-wrap">
          <table class="ag-table ag-table-experts">
            <thead>
              <tr>
                <th>名称</th>
                <th>分类</th>
                <th>状态</th>
                <th>归属</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="row in filteredExperts" :key="String(row.id)">
                <tr>
                  <td class="ag-cell-name" data-label="名称">
                    <div class="ag-name-cell">
                      <ExpertAvatar :name="row.name" :color="row.color" :icon="row.icon" :size="36" />
                      <b class="ag-name">{{ row.name }}</b>
                    </div>
                  </td>
                  <td data-label="分类">{{ row.category || '—' }}</td>
                  <td data-label="状态">
                    <StatusPill :tone="expertStatusTone(row.publishStatus)" :text="expertBadgeText(row.publishStatus)" />
                  </td>
                  <td data-label="归属">{{ expertOwnerLabel(row) }}</td>
                  <td class="ag-cell-actions" data-label="操作">
                    <div class="ag-actions">
                      <button
                        v-for="a in actionsFor(row)"
                        :key="a"
                        type="button"
                        class="ag-btn"
                        :class="actionClass(a)"
                        :disabled="rowBusyId === row.id"
                        @click="onExpertAction(a, row)"
                      >
                        {{ expertActionLabel(a) }}
                      </button>
                    </div>
                  </td>
                </tr>
                <tr v-if="expertRowErrors[String(row.id)]" class="ag-error-row">
                  <td colspan="5">
                    <p class="ag-row-error" role="alert">{{ expertRowErrors[String(row.id)] }}</p>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>

        <p v-if="expertsLoaded && experts.length > 0" class="ag-foot-note">
          {{ readOnly ? ADMIN_AGENTS_COPY.readonlyExpertFooter : ADMIN_AGENTS_COPY.expertFooter }}
        </p>
      </template>
    </SectionCard>

    <!-- ============ 待审核队列 ============ -->
    <SectionCard
      v-if="expertsLoaded && experts.length > 0"
      :title="ADMIN_AGENTS_COPY.pendingTitle"
      :note="ADMIN_AGENTS_COPY.pendingNote"
    >
      <div v-if="pendingRows.length === 0" class="ag-empty ag-empty-sm">{{ ADMIN_AGENTS_COPY.noPending }}</div>
      <ul v-else class="ag-pending-list">
        <li v-for="row in pendingRows" :key="String(row.id)" class="ag-pending-row">
          <div class="ag-pending-main">
            <ExpertAvatar :name="row.name" :color="row.color" :icon="row.icon" :size="36" />
            <div class="ag-pending-tx">
              <div class="ag-pending-title">
                <b class="ag-name">{{ row.name }}</b>
                <span v-if="row.category" class="ag-muted">{{ row.category }}</span>
              </div>
              <p class="ag-pending-sub">
                提交人：{{ row.ownerName || '未知' }}<template v-if="row.description"> · {{ row.description }}</template>
              </p>
            </div>
          </div>
          <div class="ag-actions">
            <button
              v-for="a in pendingActions"
              :key="a"
              type="button"
              class="ag-btn"
              :class="actionClass(a)"
              :disabled="rowBusyId === row.id"
              @click="onExpertAction(a, row)"
            >
              {{ expertActionLabel(a) }}
            </button>
          </div>
          <p v-if="expertRowErrors[String(row.id)]" class="ag-row-error" role="alert">
            {{ expertRowErrors[String(row.id)] }}
          </p>
        </li>
      </ul>
    </SectionCard>

    <!-- 查看弹窗（只读） -->
    <div v-if="viewTarget" class="ag-modal-mask" @click.self="closeView">
      <div class="ag-modal ag-modal-md ag-view-modal" role="dialog" aria-modal="true" aria-label="专家详情">
        <header class="ag-modal-head">
          <h3 class="ag-modal-title">专家详情</h3>
          <button type="button" class="ag-modal-close" aria-label="关闭" @click="closeView">
            <IconSpan name="x" :size="14" />
          </button>
        </header>
        <div v-if="viewLoading" class="ag-modal-state">正在读取专家详情…</div>
        <div v-else-if="viewError" class="ag-modal-state" role="alert">
          <b>{{ viewError }}</b>
          <button type="button" class="ag-btn" @click="loadViewDetail">重试</button>
        </div>
        <div v-else-if="viewDetail" class="ag-view-body">
          <header class="ag-view-head">
            <ExpertAvatar :name="viewDetail.name" :color="viewDetail.color" :icon="viewDetail.icon" :size="44" />
            <div class="ag-view-head-tx">
              <div class="ag-view-name-row">
                <h4 class="ag-view-name">{{ viewDetail.name }}</h4>
                <span class="ag-muted">{{ viewDetail.category || '未分类' }}</span>
              </div>
              <div class="ag-view-tags-line">
                <StatusPill :tone="expertStatusTone(viewDetail.publishStatus)" :text="expertBadgeText(viewDetail.publishStatus)" />
                <span class="ag-muted">归属：{{ expertOwnerLabel(viewDetail) }}</span>
              </div>
            </div>
          </header>
          <p class="ag-view-desc">{{ viewDetail.description || '暂无简介' }}</p>
          <div v-if="viewDetail.tags?.length" class="ag-tags" aria-label="标签">
            <span v-for="t in viewDetail.tags" :key="t" class="ag-tag">{{ t }}</span>
          </div>
          <div class="ag-facts">
            <div class="ag-fact">
              <b>{{ expertTypeLabel(viewDetail) }}</b>
              <span>类型</span>
            </div>
            <div class="ag-fact">
              <b>{{ viewModelLabel }}</b>
              <span>模型</span>
            </div>
            <div class="ag-fact">
              <b>{{ viewTierLabel }}</b>
              <span>推理档位</span>
            </div>
            <div class="ag-fact">
              <b>{{ viewToolsLabel }}</b>
              <span>工具</span>
            </div>
          </div>
          <section class="ag-view-section">
            <h5 class="ag-view-section-title">示例问法</h5>
            <p v-if="!viewPrompts.length" class="ag-muted">暂无示例问法</p>
            <ul v-else class="ag-prompt-list">
              <li v-for="(p, i) in viewPrompts" :key="i" class="ag-prompt-item">{{ p }}</li>
            </ul>
          </section>
          <section class="ag-view-section">
            <h5 class="ag-view-section-title">人设</h5>
            <pre class="ag-view-prompt">{{ viewDetail.systemPrompt || '—' }}</pre>
          </section>
          <p class="ag-view-foot">{{ viewFooter }}</p>
        </div>
      </div>
    </div>

    <!-- 审核记录弹窗 -->
    <div v-if="reviewsTarget" class="ag-modal-mask" @click.self="closeReviews">
      <div class="ag-modal ag-modal-sm" role="dialog" aria-modal="true" :aria-label="`审核记录 · ${reviewsTarget.name}`">
        <header class="ag-modal-head">
          <h3 class="ag-modal-title">审核记录 · {{ reviewsTarget.name }}</h3>
          <button type="button" class="ag-modal-close" aria-label="关闭" @click="closeReviews">
            <IconSpan name="x" :size="14" />
          </button>
        </header>
        <div v-if="reviewsLoading" class="ag-modal-state">正在读取审核记录…</div>
        <div v-else-if="reviewsError" class="ag-modal-state" role="alert">
          <b>{{ reviewsError }}</b>
          <button type="button" class="ag-btn" @click="loadReviews">重试</button>
        </div>
        <div v-else-if="reviewsList.length === 0" class="ag-modal-state">暂无审核记录</div>
        <ul v-else class="ag-record-list">
          <li v-for="(rec, i) in reviewsList" :key="i" class="ag-record">
            <span class="ag-record-action">{{ reviewActionLabel(rec.action) }}</span>
            <span class="ag-record-reason">{{ rec.reason || '—' }}</span>
            <span class="ag-record-op">{{ rec.operatorName || '—' }}</span>
            <span class="ag-record-time">{{ rec.createTime || '—' }}</span>
          </li>
        </ul>
      </div>
    </div>

    <!-- 驳回弹窗 -->
    <div v-if="rejectTarget" class="ag-modal-mask" @click.self="onRejectMaskClick">
      <div class="ag-modal ag-modal-sm" role="dialog" aria-modal="true" :aria-label="`驳回「${rejectTarget.name}」`">
        <header class="ag-modal-head">
          <h3 class="ag-modal-title">驳回「{{ rejectTarget.name }}」</h3>
          <button type="button" class="ag-modal-close" aria-label="关闭" :disabled="rejectBusy" @click="closeReject">
            <IconSpan name="x" :size="14" />
          </button>
        </header>
        <textarea
          ref="rejectReasonRef"
          v-model="rejectReason"
          class="ag-textarea ag-reject-reason"
          rows="4"
          maxlength="500"
          aria-label="驳回原因"
          placeholder="请填写驳回原因（必填，≤500 字）"
        ></textarea>
        <p v-if="rejectError" class="ag-form-error" role="alert">{{ rejectError }}</p>
        <footer class="ag-modal-foot">
          <button type="button" class="ag-btn" :disabled="rejectBusy" @click="closeReject">取消</button>
          <button type="button" class="ag-btn is-danger" :disabled="rejectBusy" @click="submitReject">
            {{ rejectBusy ? '提交中…' : '提交驳回' }}
          </button>
        </footer>
      </div>
    </div>

    <!-- 编辑专家弹窗 -->
    <div v-if="editOpen" class="ag-modal-mask" @click.self="onEditMaskClick">
      <div class="ag-modal ag-edit-modal" role="dialog" aria-modal="true" :aria-label="editTitle">
        <header class="ag-modal-head">
          <h3 class="ag-modal-title">{{ editTitle }}</h3>
          <button type="button" class="ag-modal-close" aria-label="关闭" :disabled="editBusy" @click="closeEdit">
            <IconSpan name="x" :size="14" />
          </button>
        </header>

        <div v-if="editLoading" class="ag-modal-state">正在读取专家详情…</div>
        <div v-else-if="editLoadError" class="ag-modal-state" role="alert">
          <b>{{ editLoadError }}</b>
          <button type="button" class="ag-btn" @click="loadEditDetail">重试</button>
        </div>

        <form v-else-if="editDetail" class="ag-ef" @submit.prevent>
          <p class="ag-ef-notice" role="status">{{ ADMIN_AGENTS_COPY.editPendingNotice }}</p>

          <div class="ag-ef-grid">
            <div class="ag-ef-field">
              <label class="ag-ef-label" for="ag-ef-name">名称</label>
              <input
                id="ag-ef-name"
                v-model="editForm.name"
                class="ag-ef-input"
                data-field="name"
                type="text"
                maxlength="30"
                placeholder="专家名称（必填，≤30 字）"
              />
              <p v-if="editErrors.name" class="ag-ef-err" data-field="name">{{ editErrors.name }}</p>
            </div>

            <div class="ag-ef-field">
              <label class="ag-ef-label" for="ag-ef-category">分类</label>
              <input
                id="ag-ef-category"
                v-model="editForm.category"
                class="ag-ef-input"
                data-field="category"
                type="text"
                list="ag-ef-category-list"
                maxlength="32"
                placeholder="选择已有分类或输入新分类（≤32 字）"
              />
              <datalist id="ag-ef-category-list">
                <option v-for="c in categories" :key="c" :value="c" />
              </datalist>
              <p v-if="editErrors.category" class="ag-ef-err" data-field="category">{{ editErrors.category }}</p>
            </div>
          </div>

          <div class="ag-ef-field" data-field="avatar">
            <span class="ag-ef-label">头像</span>
            <div class="ag-ef-avatar-row">
              <ExpertAvatar :name="editForm.name" :color="editForm.color" :icon="editForm.icon" :size="36" />
              <div class="ag-ef-avatar-tx">
                <b class="ag-ef-avatar-title">{{ editIconLabel || '未选择（默认色块 + 名字首字）' }}</b>
                <span class="ag-ef-avatar-hint">不选图标时显示色块 + 名字首字</span>
              </div>
              <div class="ag-ef-avatar-ops">
                <button type="button" class="ag-ef-avatar-btn" @click="editIconPickerOpen = true">
                  <IconSpan name="image" :size="13" />
                  选择图标
                </button>
                <button type="button" class="ag-ef-avatar-btn" :disabled="!editIconLabel" @click="resetEditIcon">恢复默认</button>
              </div>
            </div>
          </div>

          <div class="ag-ef-field" data-field="color">
            <span class="ag-ef-label">头像颜色</span>
            <div class="ag-ef-colors" role="radiogroup" aria-label="头像颜色">
              <button
                v-for="opt in EXPERT_COLOR_OPTIONS"
                :key="opt.value"
                type="button"
                class="ag-ef-color"
                :class="{ on: editForm.color === opt.value }"
                role="radio"
                :aria-checked="editForm.color === opt.value ? 'true' : 'false'"
                :aria-label="`颜色 ${opt.label}`"
                :style="{ background: expertAvatarBg(opt.value) }"
                @click="editForm.color = opt.value"
              />
            </div>
          </div>

          <div class="ag-ef-field">
            <label class="ag-ef-label" for="ag-ef-tag-input">标签</label>
            <input
              id="ag-ef-tag-input"
              v-model="editTagDraft"
              class="ag-ef-input"
              data-field="tagInput"
              type="text"
              placeholder="回车添加，最多 6 个、每个 ≤12 字"
              @keydown.enter.prevent="onEditTagEnter"
            />
            <div v-if="editForm.tags.length" class="ag-ef-tags" aria-label="已添加标签">
              <span v-for="t in editForm.tags" :key="t" class="ag-ef-tag">
                {{ t }}
                <button type="button" class="ag-ef-tag-x" :aria-label="`移除标签 ${t}`" @click="removeEditTag(t)">×</button>
              </span>
            </div>
            <p v-if="editErrors.tags || editTagError" class="ag-ef-err" data-field="tags">{{ editErrors.tags || editTagError }}</p>
          </div>

          <div class="ag-ef-field">
            <label class="ag-ef-label" for="ag-ef-quick">示例问法</label>
            <textarea
              id="ag-ef-quick"
              v-model="editForm.quickPrompts"
              class="ag-ef-textarea"
              data-field="quickPrompts"
              rows="4"
              placeholder="每行一条，最多 5 条"
            ></textarea>
            <p v-if="editErrors.quickPrompts" class="ag-ef-err" data-field="quickPrompts">{{ editErrors.quickPrompts }}</p>
          </div>

          <div class="ag-ef-field">
            <label class="ag-ef-label" for="ag-ef-desc">简介</label>
            <textarea
              id="ag-ef-desc"
              v-model="editForm.description"
              class="ag-ef-textarea"
              data-field="description"
              rows="2"
              maxlength="120"
              placeholder="一句话说清这位专家做什么（≤120 字）"
            ></textarea>
            <p v-if="editErrors.description" class="ag-ef-err" data-field="description">{{ editErrors.description }}</p>
          </div>

          <div class="ag-ef-field">
            <label class="ag-ef-label" for="ag-ef-system">人设</label>
            <textarea
              id="ag-ef-system"
              v-model="editForm.systemPrompt"
              class="ag-ef-textarea ag-ef-system"
              data-field="systemPrompt"
              rows="8"
              maxlength="4000"
              placeholder="写清角色、边界与输出要求（必填，≤4000 字）"
            ></textarea>
            <p v-if="editErrors.systemPrompt" class="ag-ef-err" data-field="systemPrompt">{{ editErrors.systemPrompt }}</p>
          </div>

          <div class="ag-ef-grid">
            <div class="ag-ef-field">
              <label class="ag-ef-label" for="ag-ef-model">模型</label>
              <select id="ag-ef-model" v-model="editForm.modelConfigId" class="ag-ef-input ag-ef-model" data-field="model">
                <option value="">继承默认</option>
                <option v-for="m in modelOptions" :key="String(m.configId)" :value="String(m.configId)">
                  {{ subagentModelDisplayLabel(m) }}
                </option>
                <option v-if="editModelFallback" :value="editForm.modelConfigId">{{ editModelFallback }}</option>
              </select>
            </div>
            <div class="ag-ef-field">
              <label class="ag-ef-label" for="ag-ef-tier">推理档位</label>
              <select id="ag-ef-tier" v-model="editForm.thinkTier" class="ag-ef-input ag-ef-tier" data-field="tier">
                <option value="">继承默认</option>
                <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
              </select>
            </div>
            <div class="ag-ef-field">
              <label class="ag-ef-label" for="ag-ef-tools">工具</label>
              <select id="ag-ef-tools" v-model="editForm.toolsMode" class="ag-ef-input ag-ef-tools-mode" data-field="tools">
                <option value="all">全部工具</option>
                <option value="readonly">仅只读</option>
                <option value="custom">自定义白名单</option>
              </select>
            </div>
          </div>

          <div v-if="editForm.toolsMode === 'custom'" class="ag-ef-field">
            <span class="ag-ef-label">自定义工具白名单</span>
            <div class="ag-ef-tool-list">
              <label
                v-for="tool in editToolOptions"
                :key="tool.name"
                class="ag-ef-tool-check"
                :class="{ on: editForm.allowedTools.includes(tool.name) }"
              >
                <input type="checkbox" :checked="editForm.allowedTools.includes(tool.name)" @change="toggleEditTool(tool.name)" />
                <code>{{ tool.name }}</code>
                <span>{{ tool.label }}</span>
              </label>
            </div>
            <p v-if="editErrors.allowedTools" class="ag-ef-err" data-field="allowedTools">{{ editErrors.allowedTools }}</p>
          </div>

          <div class="ag-ef-kb" data-kb-section>
            <h4 class="ag-ef-kb-title">知识来源</h4>

            <p v-if="editReadonly" class="ag-ef-kb-readonly" data-kb-readonly>{{ editKbReadonlySummary }}</p>

            <template v-else>
              <p v-if="editKbConnectionLoading" class="ag-ef-kb-state" data-kb-state="loading">正在读取知识库配置…</p>

              <div v-else-if="editKbConnectionError" class="ag-ef-kb-state ag-ef-kb-error" role="alert">
                <span>{{ editKbConnectionError }}</span>
                <button type="button" class="ag-ef-avatar-btn ag-ef-kb-retry" @click="loadEditKb">重试</button>
              </div>

              <p v-else-if="!editKbConfigured" class="ag-ef-kb-state" data-kb-state="unconfigured">管理员尚未配置知识库</p>

              <template v-else>
                <label class="ag-ef-kb-toggle">
                  <input v-model="editForm.kb.enabled" type="checkbox" data-field="kbEnabled" />
                  <span>启用知识来源</span>
                </label>

                <div v-if="editForm.kb.enabled" class="ag-ef-kb-fields">
                  <div class="ag-ef-field">
                    <label class="ag-ef-label" for="ag-ef-kb-connection">连接</label>
                    <select
                      id="ag-ef-kb-connection"
                      v-model="editForm.kb.connectionId"
                      class="ag-ef-input ag-ef-kb-connection"
                      data-field="kbConnectionId"
                    >
                      <option value="">请选择连接</option>
                      <option v-if="editKbConnection" :value="editKbConnection.id">{{ editKbConnectionText }}</option>
                    </select>
                    <p v-if="editErrors.kbConnectionId" class="ag-ef-err" data-field="kbConnectionId">
                      {{ editErrors.kbConnectionId }}
                    </p>
                  </div>

                  <div class="ag-ef-field">
                    <span class="ag-ef-label">可查询的知识库</span>
                    <p v-if="editKbListLoading" class="ag-ef-kb-state" data-kb-state="list-loading">正在读取可用知识库…</p>
                    <div v-else-if="editKbListError" class="ag-ef-kb-state ag-ef-kb-error" role="alert">
                      <span>{{ editKbListError }}</span>
                      <button type="button" class="ag-ef-avatar-btn ag-ef-kb-list-retry" @click="loadEditKbList">重试</button>
                    </div>
                    <p v-else-if="editVisibleKbList.length === 0" class="ag-ef-kb-state" data-kb-state="list-empty">暂无可用的知识库，请联系管理员</p>
                    <div v-else class="ag-ef-kb-list">
                      <label v-for="kb in editVisibleKbList" :key="kb.id" class="ag-ef-kb-check" :class="{ on: editForm.kb.kbIds.includes(kb.id) }">
                        <input type="checkbox" :checked="editForm.kb.kbIds.includes(kb.id)" :data-kb-id="kb.id" data-field="kbIds" @change="toggleEditKb(kb.id)" />
                        <span class="ag-ef-kb-name">{{ kb.name }}</span>
                        <span v-if="kb.documentCount !== null" class="ag-ef-kb-count">{{ kb.documentCount }} 份</span>
                      </label>
                    </div>
                    <p v-if="editErrors.kbIds" class="ag-ef-err" data-field="kbIds">{{ editErrors.kbIds }}</p>
                  </div>

                  <div class="ag-ef-grid">
                    <div class="ag-ef-field">
                      <label class="ag-ef-label" for="ag-ef-kb-topk">每次最多取</label>
                      <input
                        id="ag-ef-kb-topk"
                        v-model="editForm.kb.topK"
                        class="ag-ef-input"
                        data-field="kbTopK"
                        type="number"
                        min="1"
                        max="10"
                        step="1"
                      />
                      <p v-if="editErrors.kbTopK" class="ag-ef-err" data-field="kbTopK">{{ editErrors.kbTopK }}</p>
                    </div>
                    <div class="ag-ef-field">
                      <label class="ag-ef-label" for="ag-ef-kb-threshold">相似度门槛</label>
                      <input
                        id="ag-ef-kb-threshold"
                        v-model="editForm.kb.scoreThreshold"
                        class="ag-ef-input"
                        data-field="kbScoreThreshold"
                        type="number"
                        min="0"
                        max="1"
                        step="0.05"
                      />
                      <p v-if="editErrors.kbScoreThreshold" class="ag-ef-err" data-field="kbScoreThreshold">
                        {{ editErrors.kbScoreThreshold }}
                      </p>
                    </div>
                    <div class="ag-ef-field">
                      <label class="ag-ef-label" for="ag-ef-kb-policy">故障策略</label>
                      <select id="ag-ef-kb-policy" v-model="editForm.kb.failurePolicy" class="ag-ef-input" data-field="kbFailurePolicy">
                        <option value="DEGRADE">知识库不可用时继续回答并说明</option>
                        <option value="BLOCK">不回答并提示稍后重试</option>
                      </select>
                      <p v-if="editErrors.kbFailurePolicy" class="ag-ef-err" data-field="kbFailurePolicy">
                        {{ editErrors.kbFailurePolicy }}
                      </p>
                    </div>
                  </div>
                </div>
              </template>
            </template>
          </div>

          <p v-if="editSaveError" class="ag-ef-error" role="alert">{{ editSaveError }}</p>

          <footer class="ag-ef-foot">
            <button type="button" class="ag-btn ag-ef-cancel" :disabled="editBusy" @click="closeEdit">取消</button>
            <button v-if="!editReadonly" type="button" class="ag-btn ag-ef-submit" :disabled="editBusy" @click="onEditSave">
              {{ editBusy ? '保存中…' : '保存并提交审核' }}
            </button>
          </footer>
        </form>

        <ProjectIconPicker
          v-model:visible="editIconPickerOpen"
          :folder="editIconPickerFolder"
          :apply-icon="applyExpertIcon"
          @applied="onIconApplied"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 企业后台「管理 → 智能体与专家」第 6 个页签（专家模式二期 WP4）。
 *
 * - 子智能体：轻治理（模型 / 推理档 / 启用），其余字段回工作台「设置 → 子智能体」；
 * - 专家：全部 / 待审核 / 已停用筛选 + 归属列 + 通过 / 驳回 / 审核记录 / 编辑 / 停用 / 重新启用 / 查看；
 * - 待审核队列：查看 / 审核记录 / 驳回 / 通过（只读态只留查看 / 去工作台处理 →）；
 * - 后台编辑专家弹窗：字段顺序与工作台 ExpertForm 一致，保存走 updateExpert → 必要时 submitExpert；
 *   知识来源分节复用 ExpertForm 同款字段 / 交互，连接与可用知识库走 knowledge.ts 现有接口；
 * - 只读态：有 config 可见门但无 subagent:edit / expert:review 时隐藏全部写控件；
 * - 四态：加载骨架 / 空态 / 读取失败（保留已加载数据）/ 只读；
 * - 待审核数通过 pending-count 回传父级挂到页签角标。
 * 接口全部复用 expert.ts / subagent.ts / knowledge.ts，不新建请求层。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';
import ProjectIconPicker from '@/components/Assistant/ProjectIconPicker.vue';
import { useUserStore } from '@/store/modules/user';
import {
  EXPERT_COLOR_OPTIONS,
  addExpertTag,
  buildExpertBo,
  canManageExperts,
  canReviewExperts,
  emptyExpertForm,
  expertAvatarBg,
  expertBadgeText,
  expertCapabilityText,
  expertCategories,
  expertDetailFooterText,
  expertDetailToForm,
  expertErrorMessage,
  expertIconLabel,
  expertSaveErrorMessage,
  expertTypeLabel,
  getExpert,
  getExpertReviews,
  isLockVersionError,
  kbBindingSummary,
  kbConnectionLabel,
  pruneKbBindingToVisible,
  listExperts,
  normalizeKbConnection,
  normalizeKbKnowledgeBases,
  reviewActionLabel,
  reviewExpert,
  submitExpert,
  toggleExpert,
  unwrapExperts,
  updateExpert,
  validateExpertForm,
  type ExpertDetailVo,
  type ExpertFormErrors,
  type ExpertFormModel,
  type ExpertKbConnectionView,
  type ExpertKbKnowledgeBaseView,
  type ExpertReviewRecord,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';
import { getKbConnection, listKbKnowledgeBases } from '@/api/smartdock/assistant/knowledge';
import {
  getSubagentDefs,
  getSubagentOptions,
  overrideSubagentDef,
  toggleSubagentDef,
  type SubagentDefVo,
  type SubagentOptionsVo,
  type SubagentThinkTier
} from '@/api/smartdock/assistant/subagent';
import {
  THINK_TIER_OPTIONS,
  modelOptionLabel,
  normalizeSubagentDefs,
  normalizeSubagentOptions,
  resolveToolOptions,
  safeSubagentColor,
  subagentInitial,
  thinkTierLabel,
  toggleToolSelection,
  toolSummaryLabel
} from '@/views/smartdock/agent/settingsCapability/subagentSettings';
import {
  ADMIN_AGENTS_COPY,
  canEditExpertRow,
  expertActionLabel,
  expertAdminActions,
  expertFilterItems,
  expertOwnerLabel,
  expertStatusTone,
  filterAgents,
  isAgentsReadOnly,
  pendingQueueActions,
  pendingReviewCount,
  shouldSubmitAfterUpdate,
  subagentEnabledText,
  subagentEnabledTone,
  unlistedSubagentModel,
  validateRejectReason,
  type ExpertAdminAction,
  type ExpertListFilter
} from '../adminAgents';
import SectionCard from './SectionCard.vue';
import { modelIdDisplayName, subagentModelDisplayLabel } from '../displayCopy';

/** 子智能体当前模型显示名：优先用中文配置名，回退 modelName 时把 auto/... 路由 ID 转成人话 */
function subagentRowModelLabel(
  row: { modelConfigId?: string | number | null; modelName?: string | null },
  models: Parameters<typeof modelOptionLabel>[2]
): string {
  const raw = modelOptionLabel(row.modelConfigId, row.modelName, models);
  return raw.includes('/') ? modelIdDisplayName(raw) : raw;
}
import StatusPill from './StatusPill.vue';

const router = useRouter();
const userStore = useUserStore();
const permissions = computed(() => userStore.permissions || []);
const canEditGlobal = computed(() => canManageExperts(permissions.value));
const canReviewGlobal = computed(() => canReviewExperts(permissions.value));
const readOnly = computed(() => isAgentsReadOnly(permissions.value));
/** 子智能体写权限 = smartdock:assistant:subagent:edit（与专家编辑同一权限串） */
const canEditSubagents = computed(() => canEditGlobal.value);

const emit = defineEmits<{
  'pending-count': [count: number | null];
}>();

let alive = true;

/* ================= 子智能体：加载 + 行内轻治理 ================= */

const subagents = ref<SubagentDefVo[]>([]);
const subagentsLoaded = ref(false);
const subagentsLoading = ref(false);
const errorSubagents = ref('');
const options = ref<SubagentOptionsVo>({ models: [], tools: [] });
const optionsLoading = ref(false);
const errorOptions = ref('');
const modelOptions = computed(() => options.value.models);

const rowBusy = reactive<Record<string, boolean>>({});
const rowErrors = reactive<Record<string, string>>({});
const rowEnabledOverrides = reactive<Record<string, boolean>>({});
const rowModelOverrides = reactive<Record<string, string>>({});
const rowTierOverrides = reactive<Record<string, SubagentThinkTier | ''>>({});

let subagentsSeq = 0;

function rowKey(row: Pick<SubagentDefVo, 'id'>): string {
  return String(row.id);
}

function clearSubagentRowState() {
  for (const key of Object.keys(rowErrors)) delete rowErrors[key];
  for (const key of Object.keys(rowEnabledOverrides)) delete rowEnabledOverrides[key];
  for (const key of Object.keys(rowModelOverrides)) delete rowModelOverrides[key];
  for (const key of Object.keys(rowTierOverrides)) delete rowTierOverrides[key];
}

async function loadSubagentsBlock() {
  const my = ++subagentsSeq;
  subagentsLoading.value = true;
  optionsLoading.value = true;
  errorSubagents.value = '';
  errorOptions.value = '';
  try {
    const [defsRes, optRes] = await Promise.allSettled([getSubagentDefs(), getSubagentOptions()]);
    if (!alive || my !== subagentsSeq) return;
    if (defsRes.status === 'fulfilled') {
      const normalized = normalizeSubagentDefs(defsRes.value);
      subagents.value = [...normalized.custom, ...normalized.builtin];
      subagentsLoaded.value = true;
      clearSubagentRowState();
    } else {
      errorSubagents.value = expertErrorMessage(defsRes.reason, ADMIN_AGENTS_COPY.subagentDefsError);
    }
    if (optRes.status === 'fulfilled') {
      const raw = optRes.value;
      const normalized = normalizeSubagentOptions(raw);
      options.value = {
        models: normalized.models,
        tools: normalized.tools,
        ...(raw && Array.isArray(raw.expertTools) ? { expertTools: raw.expertTools } : {})
      };
    } else {
      errorOptions.value = ADMIN_AGENTS_COPY.subagentOptionsError;
    }
  } finally {
    if (alive && my === subagentsSeq) {
      subagentsLoading.value = false;
      optionsLoading.value = false;
    }
  }
}

function displayEnabled(row: SubagentDefVo): boolean {
  const key = rowKey(row);
  if (Object.prototype.hasOwnProperty.call(rowEnabledOverrides, key)) return rowEnabledOverrides[key];
  return row.enabled;
}

function displayModelValue(row: SubagentDefVo): string {
  const key = rowKey(row);
  if (Object.prototype.hasOwnProperty.call(rowModelOverrides, key)) return rowModelOverrides[key];
  return row.modelConfigId === null || row.modelConfigId === undefined ? '' : String(row.modelConfigId);
}

function displayTierValue(row: SubagentDefVo): SubagentThinkTier | '' {
  const key = rowKey(row);
  if (Object.prototype.hasOwnProperty.call(rowTierOverrides, key)) return rowTierOverrides[key];
  return row.thinkTier ?? '';
}

async function applySubagentUpdate(row: SubagentDefVo, nextModel: string, nextTier: SubagentThinkTier | ''): Promise<boolean> {
  if (!canEditSubagents.value) return false;
  const key = rowKey(row);
  const prevModel = displayModelValue(row);
  const prevTier = displayTierValue(row);
  if (nextModel === prevModel && nextTier === prevTier) return true;
  rowErrors[key] = '';
  rowModelOverrides[key] = nextModel;
  rowTierOverrides[key] = nextTier;
  rowBusy[key] = true;
  try {
    // 走窄更新接口，只提交模型 / 推理档两项，避免整份旧 BO 把并发改过的其它字段覆盖回旧值
    const saved = await overrideSubagentDef(row.id, {
      modelConfigId: nextModel === '' ? null : nextModel,
      thinkTier: nextTier === '' ? null : nextTier
    });
    if (saved) {
      row.modelConfigId = saved.modelConfigId ?? null;
      row.modelName = saved.modelName ?? null;
      row.thinkTier = saved.thinkTier ?? null;
      row.enabled = saved.enabled ?? row.enabled;
    } else {
      row.modelConfigId = nextModel === '' ? null : nextModel;
      row.thinkTier = nextTier === '' ? null : nextTier;
    }
    delete rowModelOverrides[key];
    delete rowTierOverrides[key];
    return true;
  } catch (e) {
    rowModelOverrides[key] = prevModel;
    rowTierOverrides[key] = prevTier;
    rowErrors[key] = expertErrorMessage(e, '模型 / 推理档保存失败，请稍后重试');
    return false;
  } finally {
    rowBusy[key] = false;
  }
}

async function onModelChange(row: SubagentDefVo, ev: Event) {
  const target = ev.target as HTMLSelectElement;
  if (!canEditSubagents.value || rowBusy[rowKey(row)]) {
    target.value = displayModelValue(row);
    return;
  }
  const prev = displayModelValue(row);
  const next = target.value;
  const ok = await applySubagentUpdate(row, next, displayTierValue(row));
  if (!ok) target.value = prev;
}

async function onTierChange(row: SubagentDefVo, ev: Event) {
  const target = ev.target as HTMLSelectElement;
  if (!canEditSubagents.value || rowBusy[rowKey(row)]) {
    target.value = displayTierValue(row);
    return;
  }
  const prev = displayTierValue(row);
  const raw = target.value;
  const next: SubagentThinkTier | '' = raw === 'fast' || raw === 'balanced' || raw === 'deep' ? raw : '';
  const ok = await applySubagentUpdate(row, displayModelValue(row), next);
  if (!ok) target.value = prev;
}

async function onToggleSubagent(row: SubagentDefVo) {
  if (!canEditSubagents.value) return;
  const key = rowKey(row);
  if (rowBusy[key]) return;
  const prev = displayEnabled(row);
  const next = !prev;
  rowErrors[key] = '';
  rowEnabledOverrides[key] = next;
  rowBusy[key] = true;
  try {
    const saved = await toggleSubagentDef(row.id, next);
    row.enabled = saved?.enabled ?? next;
    delete rowEnabledOverrides[key];
  } catch (e) {
    rowEnabledOverrides[key] = prev;
    rowErrors[key] = expertErrorMessage(e, '开关保存失败，请稍后重试');
  } finally {
    rowBusy[key] = false;
  }
}

/* ================= 专家：加载 + 筛选 + 治理操作 ================= */

const experts = ref<ExpertVo[]>([]);
const expertsLoaded = ref(false);
const expertsLoading = ref(false);
const errorExperts = ref('');
const expertFilter = ref<ExpertListFilter>('all');
const filteredExperts = computed(() => filterAgents(experts.value, expertFilter.value));
const filterItems = computed(() => expertFilterItems(experts.value));
const pendingRows = computed(() => filterAgents(experts.value, 'pending'));
const pendingActions = computed(() => pendingQueueActions(readOnly.value, canReviewGlobal.value));
const categories = computed(() => expertCategories(experts.value));
const hasListError = computed(() => !!errorSubagents.value || !!errorExperts.value);
const loadingAny = computed(() => subagentsLoading.value || optionsLoading.value || expertsLoading.value);

const expertRowErrors = reactive<Record<string, string>>({});
const rowBusyId = ref<number | string | null>(null);

let expertsSeq = 0;

function expertRowKey(row: Pick<ExpertVo, 'id'>): string {
  return String(row.id);
}

function setExpertRowError(row: ExpertVo, msg: string) {
  expertRowErrors[expertRowKey(row)] = msg;
}

function clearExpertRowError(row: ExpertVo) {
  delete expertRowErrors[expertRowKey(row)];
}

async function loadExpertsBlock() {
  const my = ++expertsSeq;
  expertsLoading.value = true;
  errorExperts.value = '';
  try {
    const res = await listExperts();
    if (!alive || my !== expertsSeq) return;
    experts.value = unwrapExperts(res);
    expertsLoaded.value = true;
    emit('pending-count', pendingReviewCount(experts.value));
  } catch (e) {
    if (!alive || my !== expertsSeq) return;
    errorExperts.value = expertErrorMessage(e, ADMIN_AGENTS_COPY.expertsError);
  } finally {
    if (alive && my === expertsSeq) expertsLoading.value = false;
  }
}

async function refreshExperts() {
  await loadExpertsBlock();
}

async function loadAll() {
  await Promise.allSettled([loadSubagentsBlock(), loadExpertsBlock()]);
}

/** 进入页签时懒加载 / 刷新（同一时间只跑一轮；已加载数据在刷新期间保留） */
function ensureLoaded() {
  if (!alive) return;
  if (loadingAny.value) return;
  void loadAll();
}

function retryAll() {
  if (loadingAny.value) return;
  void loadAll();
}

function actionsFor(row: ExpertVo): ExpertAdminAction[] {
  return expertAdminActions(row.publishStatus, {
    canEdit: canEditExpertRow(row, canEditGlobal.value),
    canReview: canReviewGlobal.value,
    readOnly: readOnly.value
  });
}

function actionClass(action: ExpertAdminAction): string {
  if (action === 'approve') return 'is-approve';
  if (action === 'reject') return 'is-reject';
  if (action === 'goto-workbench') return 'is-link';
  return '';
}

function goSubagentsWorkbench() {
  void router.push({ path: '/agent/settings', query: { s: 'subagents' } });
}

function goExpertsWorkbench() {
  void router.push({ path: '/agent/experts' });
}

async function onApprove(row: ExpertVo) {
  if (!canReviewGlobal.value) return;
  if (rowBusyId.value !== null) return;
  clearExpertRowError(row);
  rowBusyId.value = row.id;
  try {
    const detail = await getExpert(row.id);
    if (!detail) {
      setExpertRowError(row, ADMIN_AGENTS_COPY.viewLoadError);
      return;
    }
    await reviewExpert(row.id, { decision: 'approve', reason: '', lockVersion: detail.lockVersion ?? null });
    await refreshExperts();
  } catch (e) {
    if (isLockVersionError(e)) {
      setExpertRowError(row, expertSaveErrorMessage(e, ADMIN_AGENTS_COPY.approveError));
      await refreshExperts();
    } else {
      setExpertRowError(row, expertErrorMessage(e, ADMIN_AGENTS_COPY.approveError));
    }
  } finally {
    rowBusyId.value = null;
  }
}

async function onToggleExpert(row: ExpertVo, enabled: boolean) {
  if (!canEditExpertRow(row, canEditGlobal.value)) return;
  if (rowBusyId.value !== null) return;
  clearExpertRowError(row);
  rowBusyId.value = row.id;
  try {
    await toggleExpert(row.id, enabled);
    await refreshExperts();
  } catch (e) {
    if (isLockVersionError(e)) {
      setExpertRowError(row, expertSaveErrorMessage(e, ADMIN_AGENTS_COPY.toggleError));
      await refreshExperts();
    } else {
      setExpertRowError(row, expertErrorMessage(e, ADMIN_AGENTS_COPY.toggleError));
    }
  } finally {
    rowBusyId.value = null;
  }
}

/* ---------- 查看（只读详情） ---------- */

const viewTarget = ref<ExpertVo | null>(null);
const viewDetail = ref<ExpertDetailVo | null>(null);
const viewLoading = ref(false);
const viewError = ref('');
let viewSeq = 0;

async function loadViewDetail() {
  const row = viewTarget.value;
  if (!row) return;
  const my = ++viewSeq;
  viewLoading.value = true;
  viewError.value = '';
  try {
    const d = await getExpert(row.id);
    if (!alive || my !== viewSeq) return;
    if (!d) {
      viewDetail.value = null;
      viewError.value = ADMIN_AGENTS_COPY.viewLoadError;
    } else {
      viewDetail.value = d;
    }
  } catch (e) {
    if (!alive || my !== viewSeq) return;
    viewDetail.value = null;
    viewError.value = expertErrorMessage(e, ADMIN_AGENTS_COPY.viewLoadError);
  } finally {
    if (alive && my === viewSeq) viewLoading.value = false;
  }
}

function openView(row: ExpertVo) {
  viewTarget.value = row;
  viewDetail.value = null;
  viewError.value = '';
  void loadViewDetail();
}

function closeView() {
  viewSeq += 1;
  viewTarget.value = null;
  viewDetail.value = null;
  viewLoading.value = false;
  viewError.value = '';
}

const viewPrompts = computed(() =>
  (viewDetail.value?.quickPrompts ?? []).filter((p): p is string => typeof p === 'string' && p.trim() !== '')
);
const viewModelLabel = computed(() =>
  viewDetail.value ? modelOptionLabel(viewDetail.value.modelConfigId, null, modelOptions.value) : ''
);
const viewTierLabel = computed(() => (viewDetail.value ? thinkTierLabel(viewDetail.value.thinkTier) : ''));
const viewToolsLabel = computed(() => (viewDetail.value ? expertCapabilityText(viewDetail.value) : ''));
const viewFooter = computed(() => (viewDetail.value ? expertDetailFooterText(viewDetail.value) : ''));

/* ---------- 审核记录 ---------- */

const reviewsTarget = ref<ExpertVo | null>(null);
const reviewsLoading = ref(false);
const reviewsError = ref('');
const reviewsList = ref<ExpertReviewRecord[]>([]);
let reviewsSeq = 0;

async function loadReviews() {
  const row = reviewsTarget.value;
  if (!row) return;
  const my = ++reviewsSeq;
  reviewsLoading.value = true;
  reviewsError.value = '';
  try {
    const list = await getExpertReviews(row.id);
    if (!alive || my !== reviewsSeq) return;
    reviewsList.value = list;
  } catch (e) {
    if (!alive || my !== reviewsSeq) return;
    reviewsError.value = expertErrorMessage(e, ADMIN_AGENTS_COPY.reviewsLoadError);
  } finally {
    if (alive && my === reviewsSeq) reviewsLoading.value = false;
  }
}

function openReviews(row: ExpertVo) {
  if (!canReviewGlobal.value) return;
  reviewsTarget.value = row;
  reviewsList.value = [];
  reviewsError.value = '';
  void loadReviews();
}

function closeReviews() {
  reviewsSeq += 1;
  reviewsTarget.value = null;
  reviewsList.value = [];
  reviewsLoading.value = false;
  reviewsError.value = '';
}

/* ---------- 驳回（必须写原因） ---------- */

const rejectTarget = ref<ExpertVo | null>(null);
const rejectReason = ref('');
const rejectError = ref('');
const rejectBusy = ref(false);
const rejectReasonRef = ref<HTMLTextAreaElement>();

function openReject(row: ExpertVo) {
  if (!canReviewGlobal.value) return;
  clearExpertRowError(row);
  rejectTarget.value = row;
  rejectReason.value = '';
  rejectError.value = '';
  nextTick(() => rejectReasonRef.value?.focus());
}

function closeReject() {
  if (rejectBusy.value) return;
  rejectTarget.value = null;
  rejectReason.value = '';
  rejectError.value = '';
}

function onRejectMaskClick() {
  if (!rejectBusy.value) closeReject();
}

async function submitReject() {
  const row = rejectTarget.value;
  if (!row || rejectBusy.value) return;
  const err = validateRejectReason(rejectReason.value);
  if (err) {
    rejectError.value = err;
    return;
  }
  rejectBusy.value = true;
  rejectError.value = '';
  try {
    const detail = await getExpert(row.id);
    if (!detail) {
      rejectError.value = ADMIN_AGENTS_COPY.viewLoadError;
      return;
    }
    await reviewExpert(row.id, { decision: 'reject', reason: rejectReason.value.trim(), lockVersion: detail.lockVersion ?? null });
    rejectTarget.value = null;
    rejectReason.value = '';
    await refreshExperts();
  } catch (e) {
    if (isLockVersionError(e)) {
      rejectError.value = expertSaveErrorMessage(e, ADMIN_AGENTS_COPY.rejectError);
      await refreshExperts();
    } else {
      rejectError.value = expertErrorMessage(e, ADMIN_AGENTS_COPY.rejectError);
    }
  } finally {
    rejectBusy.value = false;
  }
}

/* ---------- 编辑专家弹窗（字段顺序与工作台 ExpertForm 一致） ---------- */

const editOpen = ref(false);
const editTargetId = ref<number | string | null>(null);
const editTargetName = ref('');
const editDetail = ref<ExpertDetailVo | null>(null);
const editLoading = ref(false);
const editLoadError = ref('');
const editBusy = ref(false);
const editSaveError = ref('');
const editIconPickerOpen = ref(false);
const editForm = reactive<ExpertFormModel>(emptyExpertForm());
const editErrors = reactive<ExpertFormErrors>({});
const editTagDraft = ref('');
const editTagError = ref('');
let editSeq = 0;

/* ---------- 编辑弹窗知识来源（与 ExpertForm 同字段 / 同交互） ---------- */
const editKbConnection = ref<ExpertKbConnectionView | null>(null);
const editKbConnectionLoading = ref(false);
const editKbConnectionError = ref('');
const editKbList = ref<ExpertKbKnowledgeBaseView[]>([]);
const editKbListLoading = ref(false);
const editKbListError = ref('');
let editKbSeq = 0;
let editKbListSeq = 0;

const editReadonly = computed(() => readOnly.value || !canEditGlobal.value);
const editKbConfigured = computed(() => editKbConnection.value !== null);
const editKbConnectionText = computed(() => kbConnectionLabel(editKbConnection.value));
/** 只列管理员允许专家使用的知识库范围（接口未给 allowedKbIds 时按接口返回原样展示） */
const editVisibleKbList = computed(() => {
  const allowed = editKbConnection.value?.allowedKbIds ?? null;
  if (allowed === null) return editKbList.value;
  return editKbList.value.filter((kb) => allowed.includes(kb.id));
});
const editKbReadonlySummary = computed(() => kbBindingSummary(editForm.kb));
/** 知识库清单是否读取成功（成功后才按可见范围裁剪旧勾选，读取失败时不误删） */
const editKbListReady = computed(
  () =>
    editKbConfigured.value &&
    !editKbConnectionLoading.value &&
    !editKbConnectionError.value &&
    !editKbListLoading.value &&
    !editKbListError.value
);

const editTitle = computed(
  () => `${ADMIN_AGENTS_COPY.editDialogPrefix}${editDetail.value?.name || editTargetName.value || ''}`
);
const editIconLabel = computed(() => expertIconLabel(editForm.icon));
const editIconPickerFolder = computed(() => ({
  id: 0,
  name: (editForm.name || '').trim() || editTargetName.value || '专家',
  icon: editForm.icon
}));
const editToolOptions = computed(() => resolveToolOptions(options.value.expertTools ?? options.value.tools));
const editModelFallback = computed(() => {
  const id = editForm.modelConfigId;
  if (!id) return '';
  if (modelOptions.value.some((m) => String(m.configId) === id)) return '';
  return `模型 ${id}`;
});

function clearEditErrors() {
  for (const key of Object.keys(editErrors) as Array<keyof ExpertFormErrors>) {
    delete editErrors[key];
  }
}

function resetEditKbState() {
  editKbSeq += 1;
  editKbListSeq += 1;
  editKbConnection.value = null;
  editKbConnectionLoading.value = false;
  editKbConnectionError.value = '';
  editKbList.value = [];
  editKbListLoading.value = false;
  editKbListError.value = '';
}

async function loadEditKbList() {
  const my = ++editKbListSeq;
  editKbListLoading.value = true;
  editKbListError.value = '';
  try {
    const raw = await listKbKnowledgeBases();
    if (!alive || my !== editKbListSeq) return;
    editKbList.value = normalizeKbKnowledgeBases(raw);
  } catch (e: unknown) {
    if (!alive || my !== editKbListSeq) return;
    editKbList.value = [];
    editKbListError.value = expertSaveErrorMessage(e, '可用知识库读取失败，请稍后重试');
  } finally {
    if (alive && my === editKbListSeq) editKbListLoading.value = false;
  }
}

async function loadEditKb() {
  if (editReadonly.value) {
    editKbConnectionLoading.value = false;
    return;
  }
  const my = ++editKbSeq;
  editKbConnectionLoading.value = true;
  editKbConnectionError.value = '';
  try {
    const raw = await getKbConnection();
    if (!alive || my !== editKbSeq) return;
    editKbConnection.value = normalizeKbConnection(raw);
    if (editKbConnection.value) {
      if (!editForm.kb.connectionId) editForm.kb.connectionId = editKbConnection.value.id;
      await loadEditKbList();
    } else {
      editKbListSeq += 1;
      editKbList.value = [];
      editKbListLoading.value = false;
      editKbListError.value = '';
    }
  } catch (e: unknown) {
    if (!alive || my !== editKbSeq) return;
    editKbConnection.value = null;
    editKbListSeq += 1;
    editKbList.value = [];
    editKbListLoading.value = false;
    editKbConnectionError.value = expertSaveErrorMessage(e, '知识库配置读取失败，请稍后重试');
  } finally {
    if (alive && my === editKbSeq) editKbConnectionLoading.value = false;
  }
}

function toggleEditKb(id: string) {
  const cur = Array.isArray(editForm.kb.kbIds) ? editForm.kb.kbIds : [];
  editForm.kb.kbIds = cur.includes(id) ? cur.filter((x) => x !== id) : [...cur, id];
}

async function loadEditDetail() {
  const id = editTargetId.value;
  if (id === null || id === undefined) return;
  const my = ++editSeq;
  editLoading.value = true;
  editLoadError.value = '';
  try {
    const d = await getExpert(id);
    if (!alive || my !== editSeq) return;
    if (!d) {
      editDetail.value = null;
      editLoadError.value = ADMIN_AGENTS_COPY.editLoadError;
      return;
    }
    editDetail.value = d;
    editTargetName.value = d.name || editTargetName.value;
    Object.assign(editForm, expertDetailToForm(d));
    if (editKbConnection.value && !editForm.kb.connectionId) {
      editForm.kb.connectionId = editKbConnection.value.id;
    }
    editTagDraft.value = '';
    editTagError.value = '';
    editSaveError.value = '';
    clearEditErrors();
  } catch (e) {
    if (!alive || my !== editSeq) return;
    editDetail.value = null;
    editLoadError.value = expertErrorMessage(e, ADMIN_AGENTS_COPY.editLoadError);
  } finally {
    if (alive && my === editSeq) editLoading.value = false;
  }
}

function openEdit(row: ExpertVo) {
  if (!canEditExpertRow(row, canEditGlobal.value)) return;
  editTargetId.value = row.id;
  editTargetName.value = row.name || '';
  editDetail.value = null;
  editOpen.value = true;
  editLoading.value = true;
  editLoadError.value = '';
  editBusy.value = false;
  editSaveError.value = '';
  editTagDraft.value = '';
  editTagError.value = '';
  editIconPickerOpen.value = false;
  clearEditErrors();
  resetEditKbState();
  void loadEditDetail();
  void loadEditKb();
}

function closeEdit() {
  if (editBusy.value) return;
  editSeq += 1;
  editOpen.value = false;
  editTargetId.value = null;
  editTargetName.value = '';
  editDetail.value = null;
  editLoading.value = false;
  editLoadError.value = '';
  editSaveError.value = '';
  editIconPickerOpen.value = false;
  editTagDraft.value = '';
  editTagError.value = '';
  clearEditErrors();
  resetEditKbState();
}

function onEditMaskClick() {
  if (!editBusy.value) closeEdit();
}

async function applyExpertIcon(_folderId: string | number, next: string | null): Promise<boolean> {
  editForm.icon = next;
  return true;
}

function onIconApplied(next: string | null) {
  editForm.icon = next;
  editIconPickerOpen.value = false;
}

function resetEditIcon() {
  editForm.icon = null;
}

function onEditTagEnter() {
  const res = addExpertTag(editForm.tags, editTagDraft.value);
  editTagError.value = res.error;
  if (!res.error) {
    editForm.tags = res.tags;
    editTagDraft.value = '';
  }
}

function removeEditTag(tag: string) {
  editForm.tags = editForm.tags.filter((x) => x !== tag);
}

function toggleEditTool(name: string) {
  editForm.allowedTools = toggleToolSelection(editForm.allowedTools, name);
}

async function onEditSave() {
  if (editBusy.value || !editDetail.value || editReadonly.value) return;
  clearEditErrors();
  editSaveError.value = '';
  if (editForm.kb.enabled && editKbListReady.value) {
    editForm.kb = pruneKbBindingToVisible(
      editForm.kb,
      editVisibleKbList.value.map((kb) => kb.id)
    );
  }
  const nextErrors = validateExpertForm(editForm);
  if (Object.keys(nextErrors).length > 0) {
    Object.assign(editErrors, nextErrors);
    return;
  }
  editBusy.value = true;
  try {
    const detail = editDetail.value;
    const bo = buildExpertBo(editForm, detail.lockVersion);
    const saved = await updateExpert(detail.id, bo);
    if (!saved) throw new Error(ADMIN_AGENTS_COPY.saveError);
    editDetail.value = { ...detail, ...saved };
    if (shouldSubmitAfterUpdate(saved.publishStatus)) {
      await submitExpert(detail.id);
    }
    editBusy.value = false;
    closeEdit();
    await refreshExperts();
  } catch (e) {
    editSaveError.value = expertSaveErrorMessage(e, ADMIN_AGENTS_COPY.saveError);
  } finally {
    editBusy.value = false;
  }
}

/* ---------- 统一动作分发 ---------- */

async function onExpertAction(action: ExpertAdminAction, row: ExpertVo) {
  if (action === 'goto-workbench') {
    goExpertsWorkbench();
    return;
  }
  if (action === 'view') {
    openView(row);
    return;
  }
  if (action === 'reviews') {
    openReviews(row);
    return;
  }
  if (action === 'edit') {
    openEdit(row);
    return;
  }
  if (action === 'reject') {
    openReject(row);
    return;
  }
  if (action === 'approve') {
    await onApprove(row);
    return;
  }
  if (action === 'disable') {
    await onToggleExpert(row, false);
    return;
  }
  if (action === 'enable') {
    await onToggleExpert(row, true);
  }
}

/* ---------- 键盘 Esc 关闭最上层弹窗 ---------- */

function onDocKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return;
  if (editIconPickerOpen.value) return;
  if (editOpen.value) {
    if (!editBusy.value) closeEdit();
    return;
  }
  if (rejectTarget.value) {
    if (!rejectBusy.value) closeReject();
    return;
  }
  if (reviewsTarget.value) {
    closeReviews();
    return;
  }
  if (viewTarget.value) closeView();
}

onMounted(() => {
  document.addEventListener('keydown', onDocKeydown);
});

onBeforeUnmount(() => {
  alive = false;
  subagentsSeq += 1;
  expertsSeq += 1;
  editSeq += 1;
  viewSeq += 1;
  reviewsSeq += 1;
  document.removeEventListener('keydown', onDocKeydown);
});

defineExpose({ ensureLoaded });
</script>

<style lang="scss" scoped>
.ag-pane {
  display: flex;
  flex-direction: column;
  min-width: 0;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}

/* ===== 顶部提示条 ===== */
.ag-tip {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  margin-bottom: var(--dcs-space-lg);
  padding: 10px 12px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;

  :deep(.iswap) {
    flex: none;
    margin-top: 2px;
  }
}
.ag-tip-tx {
  flex: 1;
  min-width: 0;
}
.ag-tip-info {
  border-color: var(--el-color-primary-light-7);
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}
.ag-tip-warn {
  border-color: var(--el-color-warning-light-7);
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning-dark-2);
}
.ag-tip-error {
  align-items: center;
  border-color: var(--el-color-danger-light-7);
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger);
}
.ag-tip-retry {
  flex: none;
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid currentColor;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}

/* ===== 加载骨架 / 空态 ===== */
.ag-skeleton {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 0 16px;
}
.ag-skeleton-row {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-md);
}
.ag-sk-avatar {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: var(--dcs-radius-md);
  background: var(--el-fill-color-light);
}
.ag-sk-line {
  flex: 1;
  height: 12px;
  border-radius: 999px;
  background: var(--el-fill-color-light);
}
.ag-sk-line.short {
  flex: 0 0 28%;
}

.ag-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 0;
  margin: 14px 0 16px;
  padding: 36px 16px;
  border: 1px dashed var(--el-border-color);
  border-radius: var(--dcs-radius-md);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  text-align: center;

  b {
    color: var(--dcs-text-primary);
    font-size: var(--dcs-font-lg);
    font-weight: 600;
  }
  p {
    margin: 0;
    overflow-wrap: anywhere;
  }
}
.ag-empty-sm {
  margin: 12px 0;
  padding: 20px 16px;
}

/* ===== 表格 ===== */
.ag-table-wrap {
  min-width: 0;
}
.ag-table {
  width: 100%;
  min-width: 0;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: var(--dcs-font-base);

  th {
    padding: 10px 8px;
    border-bottom: 1px solid var(--el-border-color-lighter);
    color: var(--dcs-text-secondary);
    font-size: var(--dcs-font-xs);
    font-weight: 500;
    text-align: left;
    white-space: nowrap;
  }
  td {
    padding: 10px 8px;
    border-bottom: 1px solid var(--el-border-color-lighter);
    color: var(--dcs-text-regular);
    vertical-align: middle;
    overflow-wrap: anywhere;
  }
  tr:last-child td {
    border-bottom: 0;
  }
}
@media (min-width: 761px) {
  .ag-table-subagents {
    th:nth-child(1),
    td:nth-child(1) {
      width: 22%;
    }
    th:nth-child(2),
    td:nth-child(2) {
      width: 12%;
    }
    th:nth-child(3),
    td:nth-child(3) {
      width: 18%;
    }
    th:nth-child(4),
    td:nth-child(4) {
      width: 15%;
    }
    th:nth-child(5),
    td:nth-child(5) {
      width: 10%;
    }
    th:nth-child(6),
    td:nth-child(6) {
      width: 23%;
    }
  }
  .ag-table-experts {
    th:nth-child(1),
    td:nth-child(1) {
      width: 28%;
    }
    th:nth-child(2),
    td:nth-child(2) {
      width: 15%;
    }
    th:nth-child(3),
    td:nth-child(3) {
      width: 14%;
    }
    th:nth-child(4),
    td:nth-child(4) {
      width: 13%;
    }
    th:nth-child(5),
    td:nth-child(5) {
      width: 30%;
    }
  }
}
.ag-table td.ag-cell-actions {
  text-align: right;
}
.ag-name-cell {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.ag-sub-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: var(--dcs-radius-md);
  color: var(--el-color-white);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  line-height: 1;
}
.ag-sub-name-wrap {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.ag-name {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ag-sub-origin {
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-sm);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  white-space: nowrap;
}
.ag-select {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  height: 32px;
  padding: 0 8px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-xs);

  &:disabled {
    opacity: 0.6;
    cursor: not-allowed;
  }
}
.ag-switch {
  position: relative;
  flex: none;
  width: 32px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: var(--el-fill-color-light);
  cursor: pointer;

  .ag-knob {
    position: absolute;
    top: 2px;
    left: 2px;
    width: 12px;
    height: 12px;
    border-radius: 999px;
    background: var(--dcs-text-secondary);
    transition: transform 0.15s ease;
  }
  &[aria-checked='true'] {
    border-color: var(--el-color-primary);
    background: var(--el-color-primary);

    .ag-knob {
      transform: translateX(14px);
      background: var(--el-color-white);
    }
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.ag-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}
.ag-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  min-width: 0;
}
.ag-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 30px;
  padding: 0 10px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-xs);
  line-height: 1.2;
  white-space: nowrap;
  cursor: pointer;

  &:hover:not(:disabled) {
    border-color: var(--el-color-primary-light-5);
    color: var(--el-color-primary);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
  &.is-approve {
    border-color: var(--el-color-primary);
    background: var(--el-color-primary);
    color: var(--el-color-white);
    font-weight: 600;

    &:hover:not(:disabled) {
      color: var(--el-color-white);
      opacity: 0.9;
    }
  }
  &.is-reject,
  &.is-danger {
    border-color: var(--el-color-danger-light-5);
    color: var(--el-color-danger);
  }
  &.is-link {
    min-height: 30px;
    padding: 0;
    border-color: transparent;
    background: transparent;
    color: var(--el-color-primary);

    &:hover:not(:disabled) {
      color: var(--el-color-primary);
      text-decoration: underline;
    }
  }
}
.ag-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font: inherit;
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  text-align: left;
  overflow-wrap: anywhere;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}
.ag-row-error {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ag-error-row td {
  padding-top: 0;
}
.ag-foot-note,
.ag-options-note {
  margin: 0;
  padding: 10px 0 14px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}

/* ===== 专家筛选 ===== */
.ag-filters {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  max-width: 100%;
  padding: 2px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--el-fill-color-lighter);
}
.ag-filter {
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font: inherit;
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    color: var(--dcs-text-primary);
  }
  &.on {
    border-color: var(--el-border-color);
    background: var(--el-bg-color-overlay);
    color: var(--dcs-text-primary);
    font-weight: 600;
  }
}

/* ===== 待审核队列 ===== */
.ag-pending-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}
.ag-pending-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 12px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: 0;
  }
  > .ag-actions {
    margin-left: auto;
  }
}
.ag-pending-main {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  flex: 1 1 260px;
  min-width: 0;
}
.ag-pending-tx {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.ag-pending-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.ag-pending-sub {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ag-muted {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}

/* ===== 弹窗通用 ===== */
.ag-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: var(--el-overlay-color-lighter);
}
.ag-modal {
  width: min(800px, 100%);
  max-height: calc(100vh - 32px);
  overflow-y: auto;
  box-sizing: border-box;
  padding: 20px;
  border: 1px solid var(--el-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  box-shadow: var(--el-box-shadow-light);
}
.ag-modal-sm {
  width: min(440px, 100%);
}
.ag-modal-md {
  width: min(680px, 100%);
}
.ag-modal-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
  margin-bottom: 12px;
}
.ag-modal-title {
  margin: 0;
  font-size: var(--dcs-font-xl);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ag-modal-close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color-light);
    color: var(--dcs-text-primary);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.ag-modal-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 24px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  text-align: center;

  b {
    color: var(--dcs-text-primary);
  }
}
.ag-modal-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

/* ===== 查看弹窗 ===== */
.ag-view-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.ag-view-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  min-width: 0;
}
.ag-view-head-tx {
  display: flex;
  flex-direction: column;
  gap: 6px;
  flex: 1;
  min-width: 0;
}
.ag-view-name-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}
.ag-view-name {
  margin: 0;
  font-size: var(--dcs-font-2xl);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ag-view-tags-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.ag-view-desc {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.ag-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.ag-tag {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--el-fill-color-light);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ag-facts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  padding: 12px 0;
  border-top: 1px solid var(--el-border-color-lighter);
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.ag-fact {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  min-width: 0;
  text-align: center;

  b {
    font-size: var(--dcs-font-base);
    font-weight: 600;
    overflow-wrap: anywhere;
  }
  span {
    color: var(--dcs-text-secondary);
    font-size: var(--dcs-font-xs);
  }
}
.ag-view-section {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.ag-view-section-title {
  margin: 0;
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.ag-prompt-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.ag-prompt-item {
  padding: 8px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.ag-view-prompt {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--el-fill-color-lighter);
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.ag-view-foot {
  margin: 0;
  padding-top: 10px;
  border-top: 1px solid var(--el-border-color-lighter);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}

/* ===== 审核记录 ===== */
.ag-record-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.ag-record {
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr) 96px 150px;
  gap: 8px;
  align-items: start;
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  &:last-child {
    border-bottom: 0;
  }
}
.ag-record-action {
  color: var(--dcs-text-primary);
  font-weight: 600;
}

/* ===== 驳回 ===== */
.ag-textarea {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  resize: vertical;

  &::placeholder {
    color: var(--dcs-text-placeholder);
  }
}
.ag-reject-reason {
  min-height: 96px;
}
.ag-form-error {
  margin: 6px 0 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}

/* ===== 编辑专家表单（与工作台 ExpertForm 同顺序 / 同控件） ===== */
.ag-ef {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.ag-ef-notice {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-warning);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.ag-ef-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 10px;
  min-width: 0;
}
.ag-ef-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.ag-ef-label {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.ag-ef-input,
.ag-ef-textarea {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-base);

  &::placeholder {
    color: var(--dcs-text-placeholder);
  }
}
.ag-ef-textarea {
  resize: vertical;
  line-height: 1.6;
}
.ag-ef-system {
  min-height: 140px;
}
.ag-ef-err {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ag-ef-error {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ag-ef-avatar-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 10px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color-overlay);
}
.ag-ef-avatar-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 140px;
  min-width: 0;
}
.ag-ef-avatar-title {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ag-ef-avatar-hint {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ag-ef-avatar-ops {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 6px;
  margin-left: auto;
}
.ag-ef-avatar-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-height: 30px;
  padding: 0 10px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--el-fill-color-light);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.ag-ef-colors {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.ag-ef-color {
  width: 28px;
  height: 28px;
  padding: 0;
  border: 2px solid transparent;
  border-radius: var(--dcs-radius-md);
  font-size: inherit;
  cursor: pointer;

  &.on {
    border-color: var(--dcs-text-primary);
    box-shadow: 0 0 0 2px var(--el-bg-color-overlay) inset;
  }
}
.ag-ef-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}
.ag-ef-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  min-height: 22px;
  padding: 0 4px 0 8px;
  border-radius: 999px;
  background: var(--el-fill-color-light);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xs);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ag-ef-tag-x {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1;
  cursor: pointer;

  &:hover {
    background: var(--el-bg-color-overlay);
  }
}
.ag-ef-tool-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.ag-ef-tool-check {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 4px 8px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  code {
    color: var(--dcs-text-primary);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
  &.on {
    border-color: var(--dcs-text-primary);
    color: var(--dcs-text-primary);
  }
}
.ag-ef-kb {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.ag-ef-kb-title {
  margin: 0;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  font-weight: 600;
}
.ag-ef-kb-readonly,
.ag-ef-kb-state {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ag-ef-kb-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--el-color-danger);
}
.ag-ef-kb-toggle {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  cursor: pointer;

  input {
    flex: none;
    width: 16px;
    height: 16px;
    accent-color: var(--el-color-primary);
  }
}
.ag-ef-kb-fields {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.ag-ef-kb-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.ag-ef-kb-check {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color-overlay);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  input {
    flex: none;
    width: 16px;
    height: 16px;
    accent-color: var(--el-color-primary);
  }
  &.on {
    border-color: var(--dcs-text-primary);
  }
}
.ag-ef-kb-name {
  flex: 1 1 auto;
  min-width: 0;
  overflow-wrap: anywhere;
}
.ag-ef-kb-count {
  flex: none;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.ag-ef-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.ag-ef-submit {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary);
  color: var(--el-color-white);
  font-weight: 600;

  &:hover:not(:disabled) {
    color: var(--el-color-white);
    opacity: 0.9;
  }
}

@media (max-width: 760px) {
  .ag-tip-retry {
    min-height: 44px;
  }
  .ag-table,
  .ag-table thead,
  .ag-table tbody,
  .ag-table tr,
  .ag-table th,
  .ag-table td {
    display: block;
    width: 100%;
    box-sizing: border-box;
  }
  .ag-table thead {
    display: none;
  }
  .ag-table tr {
    padding: 10px 0;
    border-bottom: 1px solid var(--el-border-color-lighter);
  }
  .ag-table tr:last-child {
    border-bottom: 0;
  }
  .ag-table td {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 10px;
    padding: 4px 0;
    border-bottom: 0;
    text-align: right;
  }
  .ag-table td::before {
    content: attr(data-label);
    flex: none;
    color: var(--dcs-text-secondary);
    font-size: var(--dcs-font-xs);
    text-align: left;
  }
  .ag-table td.ag-cell-name,
  .ag-table td.ag-cell-actions {
    justify-content: flex-start;
    text-align: left;
  }
  .ag-table td.ag-cell-name::before,
  .ag-table td.ag-cell-actions::before {
    display: none;
  }
  .ag-table td.ag-cell-name {
    padding-bottom: 6px;
  }
  .ag-table td.ag-cell-actions {
    padding-top: 6px;
  }
  .ag-table td > * {
    min-width: 0;
  }
  .ag-table .ag-select {
    flex: 1;
    width: auto;
    min-height: 44px;
  }
  .ag-table .ag-actions {
    justify-content: flex-start;
  }
  .ag-table .ag-error-row {
    padding: 0;
    border-bottom: 0;
  }
  .ag-table .ag-error-row td {
    display: block;
    padding: 0 0 8px;
    text-align: left;
  }
  .ag-table .ag-error-row td::before {
    display: none;
  }
  .ag-btn,
  .ag-link,
  .ag-ef-avatar-btn,
  .ag-filter {
    min-height: 44px;
  }
  .ag-btn {
    padding: 0 12px;
  }
  .ag-btn.is-link {
    padding: 0;
  }
  .ag-switch {
    width: 44px;
    height: 44px;
    border: 0;
    border-radius: 999px;
    background: transparent;
  }
  .ag-switch::before {
    content: '';
    position: absolute;
    left: 6px;
    top: 13px;
    width: 32px;
    height: 18px;
    border-radius: 999px;
    background: var(--el-fill-color);
    transition: background-color 0.15s ease;
  }
  .ag-switch .ag-knob {
    left: 7px;
    top: 14px;
    width: 16px;
    height: 16px;
    background: var(--el-bg-color-overlay);
    box-shadow: var(--el-box-shadow-lighter);
  }
  .ag-switch[aria-checked='true'] {
    border-color: transparent;
    background: transparent;
  }
  .ag-switch[aria-checked='true']::before {
    background: var(--el-color-primary);
  }
  .ag-switch[aria-checked='true'] .ag-knob {
    transform: translateX(14px);
    background: var(--el-color-white);
  }
  .ag-filters {
    display: flex;
    flex-wrap: wrap;
    width: 100%;
  }
  .ag-filter {
    flex: 1 1 auto;
  }
  .ag-pending-row {
    flex-direction: column;
    align-items: stretch;
  }
  .ag-pending-row > .ag-actions {
    margin-left: 0;
    justify-content: flex-start;
  }
  .ag-modal-mask {
    align-items: flex-end;
    padding: 0;
  }
  .ag-modal,
  .ag-modal-sm,
  .ag-modal-md {
    width: 100%;
    max-height: 92vh;
    border-top-left-radius: var(--dcs-radius-lg);
    border-top-right-radius: var(--dcs-radius-lg);
    padding: 16px 16px calc(16px + env(safe-area-inset-bottom));
  }
  .ag-modal-close {
    width: 44px;
    height: 44px;
  }
  .ag-facts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ag-record {
    grid-template-columns: minmax(0, 1fr);
    gap: 2px;
  }
  .ag-ef-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .ag-ef-input,
  .ag-ef-textarea,
  .ag-ef-color,
  .ag-ef-tool-check,
  .ag-ef-kb-toggle,
  .ag-ef-kb-check,
  .ag-ef-avatar-btn {
    min-height: 44px;
  }
  .ag-ef-color {
    width: 44px;
    height: 44px;
  }
  .ag-ef-avatar-ops {
    width: 100%;
    margin-left: 0;
  }
  .ag-ef-avatar-btn {
    flex: 1 1 0;
  }
  .ag-ef-tag {
    min-height: 44px;
    height: auto;
  }
  .ag-ef-tag-x {
    width: 44px;
    height: 44px;
  }
  .ag-textarea {
    min-height: 44px;
  }
}
</style>
