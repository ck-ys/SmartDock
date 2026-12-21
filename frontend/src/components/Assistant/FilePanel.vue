<template>
  <aside v-if="state.open" class="fp" :class="{ 'is-embedded': embedded }">
    <!-- 写文件总板 v1.2 Q9-1：右栏可拖宽（拖左缘），宽度会记住；手机抽屉里不出现 -->
    <div
      v-if="resizable"
      class="fp-grip"
      role="separator"
      aria-orientation="vertical"
      aria-label="拖动调整文件栏宽度"
      :aria-valuenow="state.width"
      tabindex="0"
      @pointerdown="onGripDown"
      @keydown="onGripKey"
    ></div>
    <!-- 答案区板 Q1-1（2026-12-17）：右栏顶部双页签「文件 / 审查」。文件页签保留全部原能力；
         审查页签有角标时标的是「全部回合计文件改动条数」（与「全部回合 N」同口径，避免歧义） -->
    <div v-if="!embedded" class="fp-tabs" role="group" aria-label="右侧面板页签">
      <button
        type="button"
        class="fp-wtab"
        :class="{ on: activeTab === 'files' }"
        :aria-pressed="activeTab === 'files'"
        @click="activeTab = 'files'"
      >
        <img class="fp-ic" :src="fileIconUrl('document')" alt="" aria-hidden="true" /> 文件
      </button>
      <button
        type="button"
        class="fp-wtab"
        :class="{ on: activeTab === 'review' }"
        :aria-pressed="activeTab === 'review'"
        @click="switchToReview"
      >
        审查
        <span
          v-if="reviewTotalCount > 0"
          class="fp-wtab-badge"
          :title="`全部回合计 ${reviewTotalCount} 条文件改动`"
          >{{ reviewTotalCount }}</span
        >
      </button>
      <button type="button" class="fp-close" title="收起文件栏" @click="emit('close')">收起</button>
    </div>

    <template v-if="activeTab === 'files'">
    <!-- 沙箱板 Q5-3：文件页签顶部常驻小字——同源 getSandboxMemberStatus，加载中/失败不显示 -->
    <div
      v-if="sandboxLine"
      class="fp-sandbox-line"
      :class="'is-' + sandboxLine.tone"
      :data-sandbox-line="sandboxLine.tone"
      :title="sandboxLine.title"
      role="status"
    >
      <span class="fp-sandbox-dot" aria-hidden="true"></span>
      <span class="fp-sandbox-text">{{ sandboxLine.text }}</span>
    </div>
    <!-- 项目工作区 F7：项目任务的共享文件标题（普通任务不显示，保持原样） -->
    <div v-if="isProjectTask" class="fp-shared" :title="sharedTitle">{{ sharedTitle }}</div>
    <div class="fp-head">
      <!-- Q1（板上原型 ppBack）：预览态给返回文件列表的箭头；清单态不出现 -->
      <button
        v-if="state.mode !== 'list' && state.mode !== 'pending'"
        type="button"
        class="fp-back"
        aria-label="返回文件列表"
        title="返回文件列表"
        @click="emit('back')"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" width="15" height="15" aria-hidden="true">
          <path d="M19 12H5" /><path d="m12 19-7-7 7-7" />
        </svg>
      </button>
      <img v-else class="fp-ic" :src="fileIconUrl('document')" alt="" aria-hidden="true" />
      <b class="fp-title" :class="{ compact: state.mode !== 'list' }">文件</b>
      <span v-if="displayName" class="fp-name" :class="{ 'is-flash': flash }" :title="displayPath">{{ displayName }}</span>
      <!-- Q1（板上原型 ppZoom）：预览态右上「放大」——文本 / 文档 / 图片都能进放大层。
           Q4-1 的极简管的是放大层自己的顶栏，不是这个入口；板上原型一直有它。 -->
      <button v-if="canZoom" type="button" class="fp-zoom" title="放大查看" @click="openZoom">放大</button>
      <!-- Q7=3（2026-12-07）：常驻「预览 / 原文」页签取消——查看原文、下载、历史版本收进这一个「⋯」 -->
      <div v-if="showMenu" class="fp-more-wrap">
        <button
          type="button"
          class="fp-more"
          :aria-expanded="menuOpen"
          aria-haspopup="menu"
          aria-label="更多操作"
          title="更多"
          @click.stop="menuOpen = !menuOpen"
        >
          <svg viewBox="0 0 24 24" fill="currentColor" width="15" height="15" aria-hidden="true">
            <circle cx="12" cy="12" r="1.4" /><circle cx="19" cy="12" r="1.4" /><circle cx="5" cy="12" r="1.4" />
          </svg>
        </button>
        <div v-if="menuOpen" class="fp-menu" role="menu" @click.stop>
          <button type="button" role="menuitem" class="fp-mi" :disabled="!canShowSource" @click="onShowSource">查看原文</button>
          <button type="button" role="menuitem" class="fp-mi" @click="onMenuDownload">下载</button>
          <button type="button" role="menuitem" class="fp-mi" @click="onMenuVersions">
            历史版本{{ versionCount ? ` ${versionCount}` : '' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 项目工作区 F7：当前项目上传批次（上传中 / 部分失败）——逐文件进度 + 失败列表 + 重试 -->
    <div v-if="projectUpload" class="fp-up" role="status" aria-live="polite">
      <div class="fp-up-row">
        <span class="fp-up-label">
          {{ projectUpload.status === 'uploading' ? '上传中' : '上传未全部完成' }}
          {{ projectUpload.done }}/{{ projectUpload.total }} · {{ projectUpload.percent }}%
        </span>
        <span v-if="projectUpload.currentName" class="fp-up-name" :title="projectUpload.currentName">{{
          projectUpload.currentName
        }}</span>
        <button
          v-if="projectUpload.canRetry"
          type="button"
          class="fp-up-retry"
          title="重试失败的文件"
          @click="onRetryProjectUpload"
        >
          重试
        </button>
      </div>
      <div class="fp-up-bar" aria-hidden="true"><i :style="{ width: projectUpload.percent + '%' }" /></div>
      <ul v-if="projectUpload.failures.length" class="fp-up-fails">
        <li v-for="(f, i) in projectUpload.failures" :key="i" class="fp-up-fail">
          <span class="fp-up-fname" :title="f.name">{{ f.name || '未命名文件' }}</span>
          <span class="fp-up-freason" :title="f.reason">{{ f.reason }}</span>
        </li>
      </ul>
    </div>

    <!-- 清单：标题栏文稿图标 + 「文件」进来是清单，点一个文件才显示内容。
         「没加载出来」与「还没有文件」是两件事，分开说；加载中也不谎称没有 -->
    <div v-if="state.mode === 'list'" ref="listEl" class="fp-list">
      <!-- 答案区板 Q5-1：搜索框 + 仅看变更 + 刷新（口径写清：非上传原件的助手产出/改过的文件）
           沙箱板 Q1-1（2026-12-17）：工具栏补「新建文件夹」「回收站」（删掉的 30 天内可恢复） -->
      <div class="fp-tools">
        <input
          v-model="searchQuery"
          type="search"
          class="fp-search"
          placeholder="搜索文件…"
          aria-label="搜索会话文件"
        />
        <button
          type="button"
          class="fp-chg"
          :class="{ on: changedOnly }"
          :aria-pressed="changedOnly"
          :title="CHANGED_FILES_NOTE"
          @click="changedOnly = !changedOnly"
        >
          仅看变更
        </button>
        <button type="button" class="fp-refresh" title="刷新文件清单" aria-label="刷新文件清单" @click="onRefreshClick">
          刷新
        </button>
        <button
          type="button"
          class="fp-organize-btn fp-mkdir"
          :disabled="organizeDisabled"
          :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : '新建文件夹（输入相对目录路径）'"
          @click="openMkdirForm"
        >
          新建文件夹
        </button>
        <button
          type="button"
          class="fp-organize-btn fp-trash-entry"
          :class="{ on: trashOpen }"
          :aria-expanded="trashOpen"
          :title="trashOpen ? '回到文件清单' : '回收站（删除的文件 30 天内可恢复）'"
          @click="toggleTrashView"
        >
          回收站{{ trashLoaded ? ` ${trashItems.length}` : '' }}
        </button>
      </div>
      <p v-if="changedOnly && !trashOpen" class="fp-filter-note">{{ CHANGED_FILES_NOTE }}</p>

      <!-- 沙箱板 Q1-1：整理表单（新建文件夹 / 重命名 / 移动）与删除确认，内联在清单上方 -->
      <form
        v-if="organizeForm"
        class="fp-orgform"
        :data-organize-mode="organizeForm.mode"
        @submit.prevent="submitOrganizeForm"
      >
        <label class="fp-orglabel" for="fp-orginput">
          <template v-if="organizeForm.mode === 'mkdir'">新建文件夹：输入相对目录路径（例如 归档/2026）</template>
          <template v-else-if="organizeForm.mode === 'rename'">重命名「{{ organizeForm.path }}」：只改这一段名字，不能带 /</template>
          <template v-else>移动「{{ organizeForm.path }}」到目标目录（留空 = 会话根目录）</template>
        </label>
        <input
          id="fp-orginput"
          v-model="organizeForm.value"
          class="fp-orginput"
          type="text"
          :placeholder="organizeForm.mode === 'mkdir' ? '例如：归档/2026' : organizeForm.mode === 'rename' ? '新名字' : '目标目录（留空 = 根目录）'"
          :aria-invalid="organizeError ? 'true' : undefined"
          @keydown.esc.stop="closeOrganizeForm"
        />
        <p v-if="organizeError" class="fp-org-error" role="alert">{{ organizeError }}</p>
        <div class="fp-orgactions">
          <button
            type="submit"
            class="fp-org-submit"
            :disabled="organizeDisabled"
            :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
          >
            {{ organizeForm.mode === 'mkdir' ? '创建' : organizeForm.mode === 'rename' ? '保存' : '移动' }}
          </button>
          <button type="button" class="fp-org-cancel" @click="closeOrganizeForm">取消</button>
        </div>
      </form>

      <div v-if="deleteConfirm" class="fp-orgform fp-delconfirm" role="alertdialog" aria-label="删除确认">
        <p class="fp-deltext">
          {{ deleteConfirm.isDir ? '文件夹及里面的文件' : '这个文件' }}{{ DELETE_CONFIRM_HINT }}。
          <span class="fp-delpath" :title="deleteConfirm.path">{{ deleteConfirm.path }}</span>
        </p>
        <p v-if="organizeError" class="fp-org-error" role="alert">{{ organizeError }}</p>
        <div class="fp-orgactions">
          <button
            type="button"
            class="fp-del-ok"
            :disabled="organizeDisabled"
            :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
            @click="submitDelete"
          >
            移入回收站
          </button>
          <button type="button" class="fp-del-cancel" @click="closeDeleteConfirm">取消</button>
        </div>
      </div>

      <p v-if="organizeNotice" class="fp-org-notice" role="status">{{ organizeNotice }}</p>

      <!-- 沙箱板 Q1-1：回收站列表（名称、原路径、删除时间、到期时间、大小、恢复） -->
      <div v-if="trashOpen" class="fp-trash">
        <div class="fp-trash-hd">
          <b class="fp-trash-title">回收站</b>
          <span class="fp-trash-hint">删除的文件保留 30 天，过期自动清理</span>
          <button type="button" class="fp-trash-refresh" @click="onTrashRefreshClick">刷新</button>
        </div>
        <p v-if="trashNotice" class="fp-org-notice" role="status">{{ trashNotice }}</p>
        <p v-if="trashError" class="fp-error fp-trash-error" role="alert">
          {{ trashError }}
          <button type="button" class="fp-trash-retry" @click="onTrashRefreshClick">重试</button>
        </p>
        <p v-if="trashLoading && trashItems.length === 0" class="fp-loading">正在读取回收站…</p>
        <p v-else-if="!trashLoading && !trashError && trashItems.length === 0" class="fp-empty">
          回收站是空的。删除的文件会在这里保留 30 天，30 天内可恢复。
        </p>
        <div v-else-if="trashItems.length > 0" class="fp-trash-list">
          <div v-for="item in trashItems" :key="item.trashId" class="fp-trash-row">
            <div class="fp-trash-main">
              <span class="fp-trash-name" :title="item.originalPath">
                {{ item.name }}
                <span v-if="item.isDir" class="fp-item-tag">文件夹</span>
              </span>
              <span class="fp-trash-sub">原路径：{{ item.originalPath }}</span>
              <span class="fp-trash-sub">
                删除：{{ formatTrashTime(item.deletedAt) }} · 到期：{{ formatTrashTime(item.expiresAt) }} · {{ formatBytes(item.sizeBytes) }}
              </span>
              <span class="fp-trash-exp" :class="{ expired: isTrashExpired(item.expiresAt, trashNow) }">
                {{ trashExpiryLabel(item) }}
              </span>
            </div>
            <button
              type="button"
              class="fp-trash-restore"
              :disabled="trashRestoreDisabled(item)"
              :title="trashRestoreTitle(item)"
              @click="onRestoreTrash(item)"
            >
              恢复
            </button>
          </div>
        </div>
      </div>

      <template v-else>
      <!-- 文档转换（Docker 转换运行时设计页第一期，2026-12-06）：结果还没落盘时先显示「排队中 / 转换中」，
           只报已用秒数，不编百分比；失败给「重试 / 看原文件」。做完的 PDF 出现在下面清单里。 -->
      <div v-for="t in convRows" :key="'conv-' + t.id" class="fp-item fp-conv">
        <span class="fp-item-name">{{ t.sourceName }} → PDF</span>
        <span class="fp-item-tag" :class="'is-' + convTone(t.status)">{{ t.statusText }}</span>
        <span class="fp-item-sub">
          <template v-if="t.status === 'RUNNING'">转换中 · 已用 {{ elapsed(t) }}</template>
          <template v-else-if="t.status === 'FAILED'">{{ t.errorMessage || '转换失败，原件没有改动' }}</template>
          <template v-else>排队中{{ t.attempts > 0 ? '（第 ' + (t.attempts + 1) + ' 次）' : '' }}</template>
        </span>
        <span v-if="t.status === 'FAILED'" class="fp-conv-actions">
          <button type="button" class="fp-conv-b" @click="retryConv(t.id)">重试</button>
          <button type="button" class="fp-conv-b" @click="emit('pick', t.sourcePath)">看原文件</button>
        </span>
      </div>
      <template v-if="visibleTreeRows.length > 0">
        <!-- R6-1（2026-12-08）：目录成组显示——目录行（名字 + 文件数 + 需要时「刚由助手新建」），
             顶层目录默认展开、二级收起；空目录也显示（标「空」）。
             沙箱板 Q1-1（2026-12-17）：文件与文件夹行都有「⋯」菜单（重命名 / 移动 / 删除）。 -->
        <template v-for="node in visibleTreeRows" :key="node.kind + ':' + node.path">
          <div v-if="node.kind === 'dir'" class="fp-dirrow">
            <button
              type="button"
              class="fp-item fp-dir"
              :aria-expanded="expandedDirs.has(node.path)"
              :aria-label="`文件夹 ${node.path}${node.empty ? '（空）' : '，' + node.fileCount + ' 个文件'}`"
              :style="{ paddingLeft: 12 + node.depth * 12 + 'px' }"
              @click="toggleDir(node.path)"
            >
              <span class="fp-dir-arr" aria-hidden="true">{{ expandedDirs.has(node.path) ? '▾' : '▸' }}</span>
              <img class="fp-item-ic" :src="folderIconUrl()" alt="" aria-hidden="true" />
              <span class="fp-item-name" :title="node.clipped ? node.path : undefined">{{ node.label }}</span>
              <span v-if="node.justCreated" class="fp-item-tag">刚由助手新建</span>
              <span class="fp-item-sub">{{ node.empty ? '空' : `${node.fileCount} 个文件` }}</span>
            </button>
            <div class="fp-row-more">
              <button
                type="button"
                class="fp-rowbtn"
                :aria-label="`文件夹 ${node.label} 的更多操作`"
                aria-haspopup="menu"
                :aria-expanded="rowMenu === node.path"
                title="更多"
                @click.stop="toggleRowMenu(node.path)"
              >
                <svg viewBox="0 0 24 24" fill="currentColor" width="14" height="14" aria-hidden="true">
                  <circle cx="12" cy="12" r="1.5" /><circle cx="19" cy="12" r="1.5" /><circle cx="5" cy="12" r="1.5" />
                </svg>
              </button>
              <div v-if="rowMenu === node.path" class="fp-menu fp-rowmenu" role="menu" @click.stop>
                <button
                  type="button"
                  role="menuitem"
                  class="fp-mi"
                  :disabled="organizeDisabled"
                  :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
                  @click="onRowRename(node.path, true)"
                >重命名</button>
                <button
                  type="button"
                  role="menuitem"
                  class="fp-mi"
                  :disabled="organizeDisabled"
                  :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
                  @click="onRowMove(node.path, true)"
                >移动</button>
                <button
                  type="button"
                  role="menuitem"
                  class="fp-mi"
                  :disabled="organizeDisabled"
                  :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
                  @click="onRowDelete(node.path, true)"
                >删除</button>
              </div>
            </div>
          </div>
          <div v-else class="fp-row" :style="{ paddingLeft: 12 + node.depth * 12 + 'px' }">
            <button type="button" class="fp-item" @click="emit('pick', node.path)">
              <img class="fp-item-ic" :src="fileIconUrl(node.path)" alt="" aria-hidden="true" />
              <span class="fp-item-name" :title="node.clipped ? node.path : undefined">{{ node.label }}</span>
              <span v-if="fileByPath.get(node.path)?.original" class="fp-item-tag">原件只读</span>
              <span class="fp-item-sub">{{ itemSub(fileByPath.get(node.path) as WorkspaceFileVo) }}</span>
            </button>
            <!-- 答案区板 Q5-1：每行「引用」——把路径（+ 当前版本）发到输入框上方引用条 -->
            <button
              type="button"
              class="fp-quote"
              :aria-label="`引用 ${node.label} 到输入框`"
              title="引用到输入框（只带路径与版本，不带全文）"
              @click.stop="onQuoteRow(node.path)"
            >
              引用
            </button>
            <div class="fp-row-more">
              <button
                type="button"
                class="fp-rowbtn"
                :aria-label="`${node.label} 的更多操作`"
                aria-haspopup="menu"
                :aria-expanded="rowMenu === node.path"
                title="更多"
                @click.stop="toggleRowMenu(node.path)"
              >
                <svg viewBox="0 0 24 24" fill="currentColor" width="14" height="14" aria-hidden="true">
                  <circle cx="12" cy="12" r="1.5" /><circle cx="19" cy="12" r="1.5" /><circle cx="5" cy="12" r="1.5" />
                </svg>
              </button>
              <div v-if="rowMenu === node.path" class="fp-menu fp-rowmenu" role="menu" @click.stop>
                <button type="button" role="menuitem" class="fp-mi" @click="onRowVersions(node.path)">历史版本</button>
                <button type="button" role="menuitem" class="fp-mi" @click="onRowDownload(node.path)">下载</button>
                <button
                  type="button"
                  role="menuitem"
                  class="fp-mi"
                  :disabled="organizeDisabled"
                  :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
                  @click="onRowRename(node.path, false)"
                >重命名</button>
                <button
                  type="button"
                  role="menuitem"
                  class="fp-mi"
                  :disabled="organizeDisabled"
                  :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
                  @click="onRowMove(node.path, false)"
                >移动</button>
                <button
                  type="button"
                  role="menuitem"
                  class="fp-mi"
                  :disabled="organizeDisabled"
                  :title="organizeDisabled ? ORGANIZE_BUSY_TITLE : undefined"
                  @click="onRowDelete(node.path, false)"
                >删除</button>
              </div>
            </div>
          </div>
        </template>
      </template>
      <p v-else-if="listError" class="fp-error">
        {{ listError }}
        <button type="button" class="fp-retry" @click="emit('retry')">重试</button>
      </p>
      <p v-else-if="listLoading" class="fp-loading">正在读取文件清单…</p>
      <p v-else-if="filterEmptyMessage" class="fp-empty">{{ filterEmptyMessage }}</p>
      <p v-else class="fp-empty">本会话还没有文件。让助手写一个，或上传附件。</p>
      </template>
    </div>

    <template v-else>
      <div v-if="state.mode === 'pending'" class="fp-status pending">
        {{ isDocPending ? '待生成 · 还没落盘（点「确认处理」才会生成新文件）' : isEdit ? '即将修改 · 还没落盘' : '即将写入 · 还没落盘（点「确认写入」才会写）' }}
      </div>

      <!-- 写文件总板 v1.2 Q6-1：文档工具箱的待生成态（文档没有全文，只有说明 + 前几行，来自确认卡「先看一遍」） -->
      <template v-if="isDocPending">
        <div class="fp-body">
          <p class="fp-docsum">{{ state.pending?.docSummary || '待生成的新文件' }}</p>
          <pre v-if="docLines.length > 0" class="fp-raw">{{ docPreviewText }}</pre>
        </div>
        <div class="fp-foot">
          <span class="fp-foot-hint">{{ state.pending?.docNote || '原件只读：结果另存为新文件' }}</span>
          <span class="fp-foot-loc">本会话文件夹</span>
        </div>
      </template>

      <!-- 版本切换条（Q14）：‹ 第 2 版 / 共 3 版 › -->
      <template v-else>
      <div v-if="showStepper" class="fp-vbar">
        <button type="button" class="fp-vprev" :disabled="prevDisabled" :aria-disabled="prevDisabled" :title="prevDisabled ? '已到最早版本' : '上一版'" @click="goVersion(-1)">{{ prevDisabled ? '最早' : '‹' }}</button>
        <span class="fp-vtext">第 {{ shownVersion }} 版 <span class="fp-vsep">/</span> 共 {{ content?.totalVersions }} 版</span>
        <button type="button" class="fp-vnext" :disabled="nextDisabled" :aria-disabled="nextDisabled" :title="nextDisabled ? '已到最新版本' : '下一版'" @click="goVersion(1)">{{ nextDisabled ? '最新' : '›' }}</button>
      </div>

      <!-- Q7=3（2026-12-07）：不再有常驻「预览 / 原文」页签；查看原文走右上「⋯」→ 原地切成原文 -->

      <div class="fp-body" ref="bodyEl">
        <!-- 文档 / 图片 / 压缩包的内容接口只回元数据（正文为空）；这三类由各自的查看器取字节渲染 -->
        <p v-if="savedError && !docKind && !isImg && !isZip" class="fp-error">{{ savedError }}</p>
        <p v-else-if="savedLoading && !docKind && !isImg && !isZip" class="fp-loading">正在读取…</p>
        <!-- W3c（裁定 10）：压缩包不预览字节——一句人话 ＋ 下载按钮（走右上「⋯」里的同一份下载） -->
        <div v-else-if="isZip" class="fp-zipnote">
          <p class="fp-zipnote-text">{{ ARCHIVE_PREVIEW_HINT }}</p>
          <button type="button" class="fp-b fp-b-main" @click="emit('download')">下载</button>
        </div>
        <!-- Q8-3：图片在右栏直接显示（棋盘格底 + 适应/实际大小），不套白纸 -->
        <div v-else-if="isImg" class="fp-imgwrap">
          <div class="fp-imgstage" :class="{ actual: imgFit === 'actual' }" @click="imgFit = imgFit === 'fit' ? 'actual' : 'fit'">
            <img v-if="imgUrl" :src="imgUrl" :alt="displayName" class="fp-img" :class="{ actual: imgFit === 'actual' }" @load="onImgLoad" />
            <p v-else-if="imgError" class="fp-img-note">{{ imgError }}</p>
            <p v-else class="fp-loading">正在读取图片…</p>
          </div>
        </div>
        <!-- Q9-1：四类文档直接在右栏显示（PDF 翻页 / Word 排版 / Excel 表格 / PPT 转 PDF） -->
        <DocPreview
          v-else-if="docKind && state.threadId && state.path"
          :thread-id="state.threadId"
          :path="state.path"
          :ext="ext"
          :version="state.version"
          :bytes="docBytes"
        />
        <pre v-else-if="showRaw" class="fp-raw">{{ rawText }}</pre>
        <pre v-else-if="isEdit" class="fp-raw">{{ rawText }}</pre>
        <template v-else>
          <p v-if="truncated" class="fp-trunc">只显示前 {{ formatBytes(readBytes) }}（文件共 {{ formatBytes(totalBytes) }}），完整内容请下载。</p>
          <p v-if="bigForFormat" class="fp-trunc">文件较大，先按纯文本显示；下载后可完整查看。</p>
          <div v-if="ext === 'md' && !bigForFormat" class="fp-md" v-html="markdownHtml"></div>
          <pre v-else-if="ext === 'md'" class="fp-raw">{{ rawText }}</pre>
          <!-- csv 是「表格 ＋ 分页条」两块，必须包在同一个分支里：分开写的话分页条的 v-if 会另起一条链，
               让 md / json 落进「否则显示原文」——排版结果下面跟着一份原文（2026-12-04 活体读图抓到） -->
          <template v-else-if="ext === 'csv'">
            <table class="fp-csv">
              <thead>
                <tr>
                  <th v-for="(h, i) in csvTable.headers" :key="i">{{ h }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(row, r) in csvPage" :key="r">
                  <td v-for="(cell, c) in row" :key="c">{{ cell }}</td>
                </tr>
              </tbody>
            </table>
            <div class="fp-pager">
              <button type="button" class="fp-pg" :disabled="page <= 1" :aria-disabled="page <= 1" :title="page <= 1 ? '已在首页' : '上一页'" @click="page--">{{ page <= 1 ? '已在首页' : '上一页' }}</button>
              <span class="fp-pglabel">{{ csvPager }}</span>
              <button type="button" class="fp-pg" :disabled="page >= csvPages" :aria-disabled="page >= csvPages" :title="page >= csvPages ? '已在末页' : '下一页'" @click="page++">{{ page >= csvPages ? '已在末页' : '下一页' }}</button>
            </div>
          </template>
          <VueJsonPretty v-else-if="ext === 'json' && jsonData !== null" class="fp-json" :data="jsonData" :deep="2" />
          <pre v-else class="fp-raw">{{ rawText }}</pre>
        </template>
      </div>

      <!-- 底栏只留「此刻最该做的事」：放大 / 恢复 / 版本提示。下载与历史版本收进右上「⋯」 -->
      <div class="fp-foot">
        <template v-if="state.mode === 'pending'">
          <span class="fp-foot-hint">写入之后才能下载、看历史版本</span>
          <span class="fp-foot-loc">本会话文件夹</span>
        </template>
        <template v-else-if="isImg">
          <button type="button" class="fp-b" :class="{ on: imgFit === 'actual' }" @click="imgFit = imgFit === 'fit' ? 'actual' : 'fit'">
            {{ imgFit === 'fit' ? '实际大小' : '适应窗口' }}
          </button>
          <span class="fp-foot-hint">{{ imgSizeLine }}</span>
        </template>
        <template v-else-if="isZip">
          <span class="fp-foot-hint">压缩包 · 字节原样下载</span>
        </template>
        <template v-else-if="docKind">
          <span class="fp-foot-hint">{{ docBytes != null ? formatBytes(docBytes) : '' }}</span>
        </template>
        <template v-else-if="isOld">
          <button type="button" class="fp-b fp-b-main" @click="emit('restore')">恢复成这版</button>
          <span class="fp-foot-hint">{{ writtenText }} 写入 · 不是当前版本</span>
        </template>
        <template v-else-if="content">
          <span class="fp-foot-hint">{{ content.lines }} 行 · {{ formatBytes(content.bytes) }}</span>
          <!-- 只有一个版本时不报「共 1 版」——没有版本可言，报出来只是噪音 -->
          <span v-if="versionCount > 1" class="fp-foot-loc">第 {{ shownVersion }} 版 / 共 {{ content.totalVersions }} 版</span>
          <span v-else class="fp-foot-loc">本会话文件夹</span>
        </template>
      </div>
      </template>
    </template>
    </template>

    <!-- 审查页签（答案区板 Q1-1 / Q2-1 / Q3-1）：本轮改动 / 全部回合；点文件行内嵌逐行 diff -->
    <template v-else>
      <!-- diff 视图：左上「← 审查」返回列表；顶部版本对 + 行差；版本切换下拉 -->
      <template v-if="reviewFile">
        <div class="fp-diff">
        <div class="fp-rhead">
          <button type="button" class="fp-rback" title="返回审查列表" @click="closeReviewFile">← 审查</button>
          <b class="fp-rhead-title">审查</b>
          <img class="fp-rhead-ic" :src="fileIconUrl(reviewFile.file.path)" alt="" aria-hidden="true" />
          <span class="fp-rhead-path" :title="reviewFile.file.path">{{ reviewFile.file.path }}</span>
        </div>
        <div class="fp-diffmeta">
          <span class="fp-diffsum">{{ reviewDiffSummaryText }}</span>
        </div>
        <div v-if="diffVersions.length > 1" class="fp-diffvers">
          <label class="fp-diffsel">
            <span>对比</span>
            <select
              class="fp-diff-old"
              :value="diffOld == null ? '' : String(diffOld)"
              :disabled="diffLoading"
              aria-label="对比的旧版本"
              @change="onDiffOldChange"
            >
              <option v-if="reviewFile.file.created === true" value="">新建（无上一版）</option>
              <option v-for="v in diffVersions" :key="'o' + v.version" :value="String(v.version)">第 {{ v.version }} 版</option>
            </select>
          </label>
          <span class="fp-diffarrow" aria-hidden="true">→</span>
          <label class="fp-diffsel">
            <span>到</span>
            <select
              class="fp-diff-new"
              :value="diffNew == null ? '' : String(diffNew)"
              :disabled="diffLoading"
              aria-label="对比的新版本"
              @change="onDiffNewChange"
            >
              <option v-for="v in diffVersions" :key="'n' + v.version" :value="String(v.version)">第 {{ v.version }} 版</option>
            </select>
          </label>
        </div>
        <div class="fp-diffbody" role="region" aria-label="逐行差异">
          <p v-if="diffState.status === 'loading'" class="fp-loading fp-rstate" data-review-state="loading">正在读取两版内容…</p>
          <p v-else-if="diffState.status === 'error'" class="fp-error fp-rstate" data-review-state="error">
            {{ diffState.error || '内容没读出来，请重试' }}
            <button type="button" class="fp-retry" @click="reloadReviewDiff">重试</button>
          </p>
          <p v-else-if="diffState.status === 'na'" class="fp-diffna fp-rstate" data-review-state="na">
            {{ diffState.reason || '无法逐行预览' }}
          </p>
          <p v-else-if="diffState.preview && diffState.preview.identical" class="fp-diffempty fp-rstate" data-review-state="same">
            {{ diffState.preview.empty ? '两版都是空内容，没有改动。' : '两版内容相同，没有改动。' }}
          </p>
          <template v-else-if="diffState.preview">
            <div v-for="(row, i) in diffState.preview.rows" :key="i" class="fp-drow" :class="{ 'is-add': row.kind === 'add', 'is-del': row.kind === 'del', 'is-hunk': row.kind === 'hunk', 'is-skip': row.kind === 'skip' }">
              <template v-if="row.kind === 'hunk'">
                <span class="fp-dhunk">{{ row.text }}</span>
              </template>
              <template v-else-if="row.kind === 'skip'">
                <span class="fp-dskip">{{ row.text }}</span>
              </template>
              <template v-else>
                <span class="fp-dln fp-dln-o">{{ row.oldNo ?? '' }}</span>
                <span class="fp-dln fp-dln-n">{{ row.newNo ?? '' }}</span>
                <span class="fp-dmark" aria-hidden="true">{{ row.kind === 'add' ? '+' : row.kind === 'del' ? '−' : ' ' }}</span>
                <span class="fp-dtext">{{ row.text }}</span>
              </template>
            </div>
          </template>
        </div>
        <div class="fp-difffoot">
          <span>版本来自会话文件历史，只读预览</span>
        </div>
        </div>
      </template>

      <!-- 审查列表 -->
      <template v-else>
        <div class="fp-rscope" role="group" aria-label="审查范围">
          <button
            type="button"
            class="fp-rseg"
            :class="{ on: reviewScope === 'current' }"
            :aria-pressed="reviewScope === 'current'"
            @click="setReviewScope('current')"
          >
            本轮改动 {{ currentReviewCount }}
          </button>
          <button
            type="button"
            class="fp-rseg"
            :class="{ on: reviewScope === 'all' }"
            :aria-pressed="reviewScope === 'all'"
            @click="setReviewScope('all')"
          >
            全部回合 {{ reviewTotalCount }}
          </button>
        </div>
        <div class="fp-rlist">
          <p v-if="reviewRounds.length === 0" class="fp-empty fp-rstate" data-review-state="empty">
            还没有会话回合，暂无可审查改动。
          </p>
          <template v-else>
            <!-- 本轮改动 -->
            <template v-if="reviewScope === 'current'">
              <template v-if="currentRound">
                <template v-if="currentRound.files.length > 0">
                  <p v-if="reviewStatsLoading" class="fp-loading fp-rstate" data-review-state="loading">正在读取改动行数…</p>
                  <div v-for="row in currentRound.files" :key="reviewStatKeyFor(currentRound, row)" class="fp-rrow">
                    <button type="button" class="fp-rrow-main" @click="openReviewFile(currentRound, row)">
                      <img class="fp-rrow-icon" :src="fileIconUrl(row.path)" alt="" aria-hidden="true" />
                      <span class="fp-rrow-path" :title="row.path">{{ row.path }}</span>
                      <span class="fp-rrow-stat" :title="rowStat(currentRound, row).note">
                        <template v-if="rowStat(currentRound, row).status === 'ok'">
                          <span class="fp-num-add">+{{ rowStat(currentRound, row).added }}</span>{{ ' ' }}<span class="fp-num-del">−{{ rowStat(currentRound, row).removed }}</span>
                        </template>
                        <template v-else-if="rowStat(currentRound, row).status === 'loading'">…</template>
                        <template v-else-if="rowStat(currentRound, row).status === 'error'">读取失败</template>
                        <template v-else>—</template>
                      </span>
                      <span class="fp-rrow-arrow" aria-hidden="true">›</span>
                    </button>
                    <button
                      type="button"
                      class="fp-rquote"
                      :aria-label="`引用 ${row.name} 到输入框`"
                      title="引用到输入框（只带路径与版本，不带全文）"
                      @click.stop="onQuoteReviewRow(row)"
                    >
                      引用
                    </button>
                  </div>
                  <p v-if="currentRound.failed > 0" class="fp-rmuted fp-rfailed">{{ currentRound.failed }} 个写入失败（不算改动）</p>
                </template>
                <div v-else-if="currentRound.incomplete" class="fp-rincomplete fp-rstate" data-review-state="incomplete">
                  <span>未记录到文件改动</span>
                  <span class="fp-rtag">记录不全</span>
                  <span class="fp-rmuted">{{ currentRound.incompleteNote }}</span>
                </div>
                <p v-else class="fp-empty fp-rstate" data-review-state="nochange">本轮没有改文件。</p>
              </template>
              <p v-else class="fp-empty fp-rstate" data-review-state="empty">还没有会话回合，暂无可审查改动。</p>
            </template>

            <!-- 全部回合（新→旧） -->
            <template v-else>
              <p v-if="allRounds.length === 0" class="fp-empty fp-rstate" data-review-state="empty">还没有文件改动记录。</p>
              <template v-else>
                <p v-if="reviewStatsLoading" class="fp-loading fp-rstate" data-review-state="loading">正在读取改动行数…</p>
                <div v-for="round in allRounds" :key="round.key" class="fp-rround">
                  <div class="fp-rround-hd">
                    <b class="fp-rround-title">{{ reviewRoundLabel(round) }}</b>
                    <span class="fp-rround-count">
                      {{ round.files.length > 0 ? `${round.files.length} 个文件` : '历史' }}
                    </span>
                  </div>
                  <template v-if="round.files.length > 0">
                    <div v-for="row in round.files" :key="reviewStatKeyFor(round, row)" class="fp-rrow">
                      <button type="button" class="fp-rrow-main" @click="openReviewFile(round, row)">
                        <img class="fp-rrow-icon" :src="fileIconUrl(row.path)" alt="" aria-hidden="true" />
                        <span class="fp-rrow-path" :title="row.path">{{ row.path }}</span>
                        <span class="fp-rrow-stat" :title="rowStat(round, row).note">
                          <template v-if="rowStat(round, row).status === 'ok'">
                            <span class="fp-num-add">+{{ rowStat(round, row).added }}</span>{{ ' ' }}<span class="fp-num-del">−{{ rowStat(round, row).removed }}</span>
                          </template>
                          <template v-else-if="rowStat(round, row).status === 'loading'">…</template>
                          <template v-else-if="rowStat(round, row).status === 'error'">读取失败</template>
                          <template v-else>—</template>
                        </span>
                        <span class="fp-rrow-arrow" aria-hidden="true">›</span>
                      </button>
                      <button
                        type="button"
                        class="fp-rquote"
                        :aria-label="`引用 ${row.name} 到输入框`"
                        title="引用到输入框（只带路径与版本，不带全文）"
                        @click.stop="onQuoteReviewRow(row)"
                      >
                        引用
                      </button>
                    </div>
                    <p v-if="round.failed > 0" class="fp-rmuted fp-rfailed">· {{ round.failed }} 个写入失败</p>
                  </template>
                  <div v-else-if="round.incomplete" class="fp-rincomplete fp-rstate" data-review-state="incomplete">
                    <span>未记录到文件改动</span>
                    <span class="fp-rtag">记录不全</span>
                    <span class="fp-rmuted">{{ round.incompleteNote || '工具结果只留前 120 字' }}</span>
                  </div>
                  <p v-else class="fp-empty">这一轮没有文件改动。</p>
                </div>
                <p v-if="showHistoryNote" class="fp-rnote">
                  历史回合从工具结果摘要恢复，可能缺文件或版本号；「本轮」数据是准的。
                </p>
              </template>
            </template>
          </template>
        </div>
      </template>
    </template>

    <!-- Q6-1：历史版本改成居中弹窗（窄档贴底抽屉），入口在右上「⋯」与行内「⋯」 -->
    <VersionModal
      :open="versionsOpen"
      :path="displayPath"
      :versions="versions"
      :current-version="shownVersion"
      @close="onVersionsClose"
      @view="onVersionView"
      @restore="onVersionRestore"
      @download="onVersionDownload"
    />
    <!-- Q3-1 / Q4-1：放大层（深色沉浸 + 极简工具条） -->
    <DocZoomOverlay
      :open="zoomOpen"
      :thread-id="state.threadId ?? ''"
      :path="state.path ?? ''"
      :ext="ext"
      :version="state.version"
      :bytes="docBytes"
      :is-image="isImg"
      @close="zoomOpen = false"
      @download="emit('download')"
    />
  </aside>
</template>

<script setup lang="ts">
/**
 * 右侧文件栏（写文件拍板板 Q11-1 / Q13-1 / Q14-1，2026-12-04）。
 *
 * 三种样子：写之前（pending，全文还没落盘）/ 写之后（当前版，可看历史版本、下载）/ 旧版本
 * （‹ 第 2 版 / 共 3 版 ›，可恢复成这版）。预览按类型分：md 排版、csv 表格（每页 100 行）、
 * json 树、txt 原文；每一类都能切「原文」。状态在 filePanel 单例里，本组件只负责展示与发事件。
 */
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import {
  listConversionTasks,
  retryConversion,
  type ConversionTaskVo
} from '@/api/smartdock/assistant/conversion';
import VueJsonPretty from 'vue-json-pretty';
import 'vue-json-pretty/lib/styles.css';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import { isBusinessErrorCode } from '@/utils/businessError';
import { filePanel, sandboxLineModel, type SandboxLineModel } from './filePanel';
import { pickDisplayBytes } from './filePanelBytes';
import {
  DELETE_CONFIRM_HINT,
  ORGANIZE_BUSY_TITLE,
  baseNameOf,
  descendantPaths,
  dirNameOf,
  formatTrashTime,
  isPathAffectedByDelete,
  isTrashExpired,
  organizeErrorMessage,
  renamedPath,
  trashExpiryText,
  validateMoveTarget,
  validateNewFolderPath,
  validateRenameName
} from './fileOrganize';
import { getSandboxMemberStatus } from '@/api/smartdock/assistant/runtime';
import { ARCHIVE_PREVIEW_HINT, docShapeLine, extOf, formatBytes, isDocPath, isImagePath, isZipPath } from './fileCard';
import {
  csvPagerLabel,
  docKindOf,
  FORMAT_RENDER_MAX_CHARS,
  imagePixelRatio,
  IMAGE_RENDER_MAX_BYTES,
  imageTooLargeToRender,
  paginate,
  parseCsvTable,
  renderMarkdown,
  type DocKind
} from './filePreview';
import { relTime } from './time';
import { createImageLoadSeq } from './imageSeq';
import {
  deleteWorkspaceFile,
  downloadWorkspaceFile,
  getWorkspaceFileContent,
  listWorkspaceFileVersions,
  listWorkspaceFilesWithDirs,
  listWorkspaceTrash,
  mkdirWorkspaceFolder,
  moveWorkspaceFile,
  renameWorkspaceFile,
  restoreWorkspaceTrash
} from '@/api/smartdock/assistant/workspaceFile';
import VersionModal from './VersionModal.vue';
import DocZoomOverlay from './DocZoomOverlay.vue';
import {
  getWorkspaceDocInfo,
  type WorkspaceFileContentVo,
  type WorkspaceFileListVo,
  type WorkspaceFileVersionVo,
  type WorkspaceFileVo,
  type WorkspaceTrashItemVo
} from '@/api/smartdock/assistant/workspaceFile';
import { buildFileTree, defaultExpanded, sessionOpenedAtOf, type FileTreeDir, type FileTreeNode } from './fileTree';
import { DIFF_MAX_LINES } from './turnFiles';
import {
  collectReviewRounds,
  currentReviewFileCount,
  reviewFileCount,
  reviewRoundLabel,
  reviewRoundsFor,
  reviewStatKey,
  type ReviewFileRow,
  type ReviewRound,
  type ReviewScope,
  type ReviewTurnLike
} from './reviewGroups';
import {
  formatDiffSummary,
  formatDiffVersionPair,
  isBinaryWorkspacePath,
  previewLineDiff,
  type DiffPreview
} from './reviewDiff';
import { buildFilteredFlatRows, CHANGED_FILES_NOTE, filterWorkspaceFiles } from './filePanelFilter';
import type { FileQuoteRef } from './fileQuote';
import { fileIconUrl, folderIconUrl } from './fileIcon';
import { folderWorkspace } from './folderWorkspaceStore';
import { folderUploadStore, folderUploadKey } from './folderUploadStore';

const props = withDefaults(
  defineProps<{
    content?: WorkspaceFileContentVo | null;
    versions?: WorkspaceFileVersionVo[];
    loading?: boolean;
    error?: string;
    /** 手机抽屉里不显示拖宽的把手（宽度由抽屉自己定） */
    resizable?: boolean;
    /** 宿主给的拖宽上限（按真实容器宽算，保证正文还留得下）；不传就按 filePanel 自己的上限 */
    maxWidth?: number;
    /** 会话回合列表（审查页签从回合 steps 收集文件改动；不改 TURN 数据形状） */
    turns?: ReviewTurnLike[];
    /** 助手正在运行：新建文件夹 / 重命名 / 移动 / 删除 / 回收站恢复一律禁用（沙箱板 Q1-1） */
    busy?: boolean;
    /** WP-E：嵌在 WorkspaceSidePane 里时隐藏自带的「文件 / 审查」页签条，页签由 tab prop 控制 */
    embedded?: boolean;
    /** 嵌入模式下的当前页签（files / review）；非嵌入时忽略，走内部 activeTab */
    tab?: 'files' | 'review';
  }>(),
  // 布尔 prop 缺省会被 Vue 当成 false——不显式给默认值，宽屏右栏就没有把手
  { resizable: true, busy: false, embedded: false, tab: 'files' }
);

const emit = defineEmits<{
  close: [];
  restore: [];
  download: [];
  version: [version: number];
  pick: [path: string];
  retry: [];
  /** Q1：预览头返回箭头——回到本会话文件清单 */
  back: [];
  /** Q6-1：「下载这一版」——与「下载当前版」分开，宿主按版本号取字节 */
  versionDownload: [version: number];
  /** 答案区板 Q5-1：文件行「引用」→ 宿主转给输入框上方引用条 */
  quote: [ref: FileQuoteRef];
  /** WP-E：嵌入模式下页签切换上浮给 WorkspaceSidePane（siderTabs） */
  'update:tab': [tab: 'files' | 'review'];
}>();

const state = filePanel.state;
/** Q9-1：四类文档查看器按需加载（PDF/Word/Excel 三个库都不小，只开文本的人不该下载它们） */
const DocPreview = defineAsyncComponent(() => import('./DocPreview.vue'));
/** Q7=3（2026-12-07）：不再有常驻页签；「查看原文」是右上「⋯」里的一次性动作，
 *  原地把正文切成原文，再点一次切回排版（按钮文案跟着变） */
const showRawMode = ref(false);
const page = ref(1);
const versionsOpen = ref(false);
/** 预览头「⋯」菜单开着没有 */
const menuOpen = ref(false);
/** 清单里哪一行开着「⋯」（同时只开一行） */
const rowMenu = ref<string | null>(null);
/** 放大层 */
const zoomOpen = ref(false);
/** 图片：适应窗口 / 实际大小（照 ZCode 图片预览的两档） */
const imgFit = ref<'fit' | 'actual'>('fit');
const imgUrl = ref('');
const imgError = ref('');
const imgNatural = ref<{ w: number; h: number }>({ w: 0, h: 0 });
let imgBlobUrl: string | null = null;
/** 图片加载的序号守卫（回修 W5，2026-12-08）：连点几个版本对比时，后回的旧版本不许盖掉新的（照文本 textSeq 的口径） */
const imgSeq = createImageLoadSeq();

const listError = computed(() => state.listError);

/* ---- 项目工作区 F7：项目任务共享文件标题 + 当前项目上传批次（进度 / 失败列表 / 重试） ---- */
// 仅「已打开会话且归属某项目」时显示（草稿或普通任务不显示，普通任务界面保持原样）
const isProjectTask = computed(() => !folderWorkspace.draftMode && folderWorkspace.currentFolderId !== null);
const sharedTitle = computed(() => sharedFilesTitle(folderWorkspace.currentFolder?.name ?? '', state.files.length));
const projectBatch = computed(() =>
  isProjectTask.value ? folderUploadStore.getBatch(folderWorkspace.currentFolderId) ?? null : null
);
const projectUpload = computed(() => filePanelUploadModel(projectBatch.value));
function onRetryProjectUpload(): void {
  if (!isProjectTask.value) {
    return;
  }
  void folderUploadStore.retryFailed(folderUploadKey(folderWorkspace.currentFolderId));
}
// 上传结束（含重试后再次结束）：强制刷新清单（旧在途请求作废，见 filePanel.refreshList）
watch(
  () => projectBatch.value?.status ?? '',
  (status, old) => {
    if ((status === 'done' || status === 'failed') && status !== old && state.threadId) {
      void filePanel.refreshList({ force: true });
    }
  }
);

// ── 目录树形（运行环境与文档工具链板 R6-1，2026-12-08）：只动清单渲染——
//    上传 / 预览 / 下载 / 历史版本 / 删除不经过这里。「刚由助手新建」只在本会话内标
//    （createdByAssistant 且建立时间晚于本会话首次打开），关掉会话再回来就不标了。
const treeDirs = ref<FileTreeDir[]>([]);
/** 本会话本次打开的时刻（毫秒）：树的 justCreated 判据（按会话记，文件栏关掉再开不重置） */
const sessionOpenedAt = computed(() => sessionOpenedAtOf(state.threadId));
/** 展开的目录集合：顶层默认展开、二级收起；用户收起过的不再被刷新顶回去 */
const expandedDirs = ref(new Set<string>());
/** 见过的顶层目录（刷新后新出现的才默认展开，用户收过的不顶回去） */
const seenTopDirs = new Set<string>();
const treeRoot = computed(() => buildFileTree(state.files, treeDirs.value, sessionOpenedAt.value));
// 答案区板 Q5-1：文件页签工具栏——搜索 / 仅看变更（非上传原件的助手产出/改过的文件）/ 刷新
const searchQuery = ref('');
const changedOnly = ref(false);
const filterActive = computed(() => changedOnly.value || searchQuery.value.trim() !== '');
const filteredFiles = computed(() =>
  filterWorkspaceFiles(state.files, { query: searchQuery.value, changedOnly: changedOnly.value })
);
const visibleTreeRows = computed(() => {
  if (filterActive.value) {
    return buildFilteredFlatRows(filteredFiles.value);
  }
  const out: FileTreeNode[] = [];
  const walk = (nodes: FileTreeNode[]) => {
    for (const n of nodes) {
      out.push(n);
      if (n.kind === 'dir' && expandedDirs.value.has(n.path)) {
        walk(n.children);
      }
    }
  };
  walk(treeRoot.value);
  return out;
});
const filterEmptyMessage = computed(() => {
  if (!filterActive.value || state.files.length === 0) {
    return '';
  }
  if (searchQuery.value.trim()) {
    return '没有匹配的文件';
  }
  return '没有变更的文件（仅看变更只列非上传原件的助手产出/改过的文件）';
});
const fileByPath = computed(() => {
  const m = new Map<string, WorkspaceFileVo>();
  for (const f of state.files) {
    m.set(f.path, f);
  }
  return m;
});
function toggleDir(path: string): void {
  const next = new Set(expandedDirs.value);
  if (next.has(path)) {
    next.delete(path);
  } else {
    next.add(path);
  }
  expandedDirs.value = next;
}
async function loadTreeDirs(): Promise<void> {
  const tid = state.threadId;
  if (!tid) {
    return;
  }
  try {
    const res = await listWorkspaceFilesWithDirs(tid);
    if (state.threadId !== tid) {
      return;    // 拉的过程中切了会话：结果作废（与清单同一口径）
    }
    treeDirs.value = res.dirs ?? [];
  } catch {
    if (state.threadId === tid) {
      treeDirs.value = [];    // 拉不到目录就不成组显示，文件照旧平铺，不弹错
    }
  }
}
watch(
  () => state.threadId,
  () => {
    treeDirs.value = [];
    expandedDirs.value = new Set();
    seenTopDirs.clear();
  }
);
watch(
  () => [state.threadId, state.files] as const,
  () => {
    void loadTreeDirs();
  },
  { immediate: true }
);
// 刷新后新出现的顶层目录补进展开集（默认展开一级；用户手动收过的不动）
watch(treeRoot, (root) => {
  const next = new Set(expandedDirs.value);
  let changed = false;
  for (const n of root) {
    if (n.kind === 'dir' && !seenTopDirs.has(n.path)) {
      seenTopDirs.add(n.path);
      next.add(n.path);
      changed = true;
    }
  }
  if (changed) {
    expandedDirs.value = next;
  }
});

// ── 文档转换（设计页第一期，2026-12-06）：只显示「排队中 / 转换中 / 失败」三档；
//    做完的 PDF 已经是清单里的真实文件，不再重复一行。轮询失败下一轮再查，不把任务判死。
const conversions = ref<ConversionTaskVo[]>([]);
const convRows = computed(() =>
  conversions.value.filter((t) => t.status === 'QUEUED' || t.status === 'RUNNING' || t.status === 'FAILED')
);
const clock = ref(Date.now());
let convTimer: ReturnType<typeof setInterval> | null = null;
let clockTimer: ReturnType<typeof setInterval> | null = null;
let convPending = false;
/** 轮询被 401 挡过（登录过期 / 被顶号）：停表。12 机器日志里抓到过——令牌失效后右栏还拿它每 2 秒
 *  打一次。面板再动一下（打开 / 切文件 / 切会话，说明用户还在这页上、令牌可能已经续上）才重新起 */
let convHalted = false;

function convTone(status: string): string {
  if (status === 'RUNNING') return 'busy';
  if (status === 'FAILED') return 'bad';
  return 'queued';
}

/** 只报已用秒数，不编百分比（LibreOffice 没有可靠的页级进度） */
function elapsed(t: ConversionTaskVo): string {
  if (!t.startedAt) return '0 秒';
  return `${Math.max(0, Math.floor((clock.value - t.startedAt) / 1000))} 秒`;
}

async function refreshConversions(): Promise<void> {
  if (convHalted || !state.open || state.mode !== 'list' || !state.threadId) {
    return;
  }
  const threadId = state.threadId;
  try {
    const rows = await listConversionTasks(threadId);
    // 等回包的时候切了会话：旧会话的任务不许进新会话的清单（第二轮多审 hy4fh P2-1）
    if (state.threadId !== threadId) {
      return;
    }
    conversions.value = rows;
    const pending = rows.some((t) => t.status === 'QUEUED' || t.status === 'RUNNING');
    if (convPending && !pending) {
      // 刚做完：结果 PDF 已经落盘，重拉清单让它出现在「本会话文件」里
      await filePanel.refreshList();
    }
    convPending = pending;
  } catch (e) {
    if (isBusinessErrorCode(e, 401)) {
      convHalted = true;
      return;
    }
    // 别的失败（网络抖动）就等下一轮；不能因为一次失败把任务显示成失败
  }
}

async function retryConv(id: number): Promise<void> {
  try {
    await retryConversion(id);
    await refreshConversions();
  } catch (e) {
    // 后端的人话在响应体里，直接读 e.message 只会拿到英文的「Request failed with status code …」
    ElMessage.error(await fileErrorMessage(e, '重试失败，稍后再试'));
  }
}

watch(
  () => state.threadId,
  () => {
    // 换了会话：上一个会话的「排队中 / 转换中」先清掉，别等新会话的回包（回包失败就会一直留着）
    conversions.value = [];
    convPending = false;
  }
);
watch(
  () => [state.open, state.mode, state.threadId] as const,
  () => {
    convHalted = false;
    void refreshConversions();
  },
  { immediate: true }
);
watch(
  () => convRows.value.some((t) => t.status === 'RUNNING'),
  (running) => {
    if (running && !clockTimer) {
      clockTimer = setInterval(() => (clock.value = Date.now()), 1000);
    } else if (!running && clockTimer) {
      clearInterval(clockTimer);
      clockTimer = null;
    }
  },
  { immediate: true }
);
onMounted(() => {
  convTimer = setInterval(() => void refreshConversions(), 2000);
});
onBeforeUnmount(() => {
  if (convTimer) clearInterval(convTimer);
  if (clockTimer) clearInterval(clockTimer);
});
/** 清单还在路上：有会话、没加载完、也没失败过 */
const listLoading = computed(() => !!state.threadId && !state.listLoaded && !state.listError);

/** 重复点同一个文件（板 Q11：只聚焦，不重开）：面板已经在它上面，就把它滚回顶部、文件名闪一下。
 *  原先只发信号没人接——用户再点一次看不到任何反应（多审 4 席 S4-02）。
 *  flush: 'post'——等 DOM 更新完再滚（v-if 的面板刚出现时也能拿到滚动容器） */
const bodyEl = ref<HTMLElement | null>(null);
const listEl = ref<HTMLElement | null>(null);
const flash = ref(false);
let flashTimer: ReturnType<typeof setTimeout> | undefined;
watch(
  () => state.focusTick,
  (tick) => {
    if (!tick) {
      return;
    }
    const scroller = state.mode === 'list' ? listEl.value : bodyEl.value;
    if (scroller) {
      scroller.scrollTop = 0;
    }
    flash.value = true;
    clearTimeout(flashTimer);
    flashTimer = setTimeout(() => {
      flash.value = false;
    }, 900);
  },
  { flush: 'post' }
);
onBeforeUnmount(() => clearTimeout(flashTimer));

const isEdit = computed(() => state.pending?.action === 'edit');
/** 写文件总板 v1.2 Q6-1：文档工具箱的「待生成」态（没有全文，只有说明和前几行） */
const isDocPending = computed(() => state.mode === 'pending' && state.pending?.kind === 'doc');
const docLines = computed(() => state.pending?.docPreview ?? []);
const docPreviewText = computed(() => docLines.value.join("\n"));

/** 清单一行：文档给形状（几张表几行几列 / 几段 / 几页），纯文本给行数；压缩包标「压缩包」（行数是文本的概念，恒 0 不写假数字）；
 *  形状由后端文档引擎算（doc-info），取不到就只显示大小——不猜 */
const docShapes = ref<Record<string, string>>({});
function itemSub(f: WorkspaceFileVo): string {
  const last = `第 ${f.version} 版`;
  if (isZipPath(f.path)) {
    return `压缩包 · ${formatBytes(f.bytes)} · ${last}`;
  }
  if (!isDocPath(f.path)) {
    return `${f.lines} 行 · ${last}`;
  }
  const shape = docShapes.value[f.path];
  return [shape, formatBytes(f.bytes), last].filter(Boolean).join(' · ');
}
async function loadDocShapes(): Promise<void> {
  const tid = state.threadId;
  if (!tid || state.mode !== 'list') {
    return;
  }
  for (const f of state.files) {
    if (!isDocPath(f.path) || docShapes.value[f.path] !== undefined) {
      continue;
    }
    try {
      const info = await getWorkspaceDocInfo(tid, f.path);
      docShapes.value = { ...docShapes.value, [f.path]: docShapeLine(info) || info?.note || '' };
    } catch {
      // 算不出形状不挡清单：留下空串（这一行只显示大小），下次进清单再试
      docShapes.value = { ...docShapes.value, [f.path]: '' };
    }
  }
}
watch(
  () => [state.mode, state.threadId, state.files.map((f) => `${f.path}:${f.version}`).join('|')] as const,
  () => void loadDocShapes(),
  { immediate: true }
);
/** 「读取失败 / 正在读取」只属于「已落盘的文件」：写之前（pending）的全文是确认卡带来的、不用请求，
 *  宿主上一个文件留下的错误 / 读取中不许盖住它（多审二轮第 2 席 S2-2） */
const savedError = computed(() => (state.mode === 'saved' ? props.error ?? '' : ''));
const savedLoading = computed(() => state.mode === 'saved' && !!props.loading);
const displayPath = computed(() => state.pending?.path ?? state.path ?? '');
const displayName = computed(() => displayPath.value.split('/').pop() ?? '');
const ext = computed(() => extOf(displayPath.value));
/** 四类文档走专门的查看器（PDF 翻页 / Word / Excel / PPT→PDF）；其余仍按文本预览 */
const docKind = computed<DocKind | null>(() => (state.mode === 'saved' ? docKindOf(ext.value) : null));
/** Q8-3：图片走独立的图片舞台（右栏与放大层），与文档查看器互斥 */
const isImg = computed(() => state.mode === 'saved' && isImagePath(displayPath.value));
/** W3c（裁定 10）：压缩包不取文本、不渲染——预览区只给一句人话 ＋ 下载按钮 */
const isZip = computed(() => state.mode === 'saved' && isZipPath(displayPath.value));
/** 预览头的「⋯」只在「有内容可操作」时出现（清单页不出现，避免两步都只好点它一次） */
const showMenu = computed(() => state.mode === 'saved' || state.mode === 'pending');
/** 图片 / 压缩包没有「原文」可看：菜单项置灰（Q7=3 备注；W3c 压缩包同理） */
const canShowSource = computed(() => !isImg.value && !isZip.value);
const versionCount = computed(() => props.content?.totalVersions ?? versions.value.length);
/** 「查看原文」切换后的正文口径：图片 / 文档 / 压缩包没有原文 */
const showRaw = computed(() => showRawMode.value && !isImg.value && !isZip.value && !docKind.value);
/** Q1：预览头「放大」在已保存的文件上一律可用——文本、文档、图片都能进放大层，
 *  放大层里文本落白纸、文档交给查看器、图片走棋盘格。压缩包除外（W3c）：它不预览，放大层把它当文本、
 *  正文却是空的，进去只会看到一张空白纸 */
const canZoom = computed(() => state.mode === 'saved' && !!state.path && !!state.threadId && !isZip.value);
const imgSizeLine = computed(() => {
  const parts: string[] = [];
  if (imgNatural.value.w && imgNatural.value.h) {
    parts.push(`${imgNatural.value.w} × ${imgNatural.value.h}`);
  }
  if (docBytes.value) {
    parts.push(formatBytes(docBytes.value));
  }
  const ratio = imagePixelRatio(displayPath.value);
  if (ratio > 1) {
    parts.push(`@${ratio}x`);
  }
  return parts.join(' · ');
});
/** 保险线用的字节数：清单里的真数是「当前版」的——看历史版本时优先信内容接口给的那一版，
 *  没带版本号才用清单的（回修 W5，2026-12-08；取哪个的口径钉在 filePanelBytes 里） */
const docBytes = computed(() =>
  pickDisplayBytes({
    version: state.version,
    listedBytes: state.files.find((f) => f.path === state.path)?.bytes,
    contentBytes: props.content?.bytes
  })
);

/** 写之前的正文：确认卡带来什么就显示什么——write 是整份全文，edit 是差异行（− 原来的 / + 改成的）。
 *  改文件不带文件全文，所以算不出「改完以后的样子」；早先在差异行上又做一次替换，单行替换会把
 *  删掉的那行也改成新值、多行替换退成「旧 → 新」一整串（第二轮多审代 m4 席 P1-1 / P2-1） */
const pendingText = computed(() => state.pending?.content ?? '');

const savedText = computed(() => props.content?.content ?? '');
const rawText = computed(() => (state.mode === 'pending' ? pendingText.value : savedText.value));
const truncated = computed(() => state.mode !== 'pending' && !!props.content?.truncated);
const totalBytes = computed(() => props.content?.totalBytes ?? 0);

/** 服务端实际读了多长（截断时 = 上限）：提示按真数说，不再写死 256 KB */
const readBytes = computed(() => props.content?.bytes ?? 0);

/** md / json 太大时不再排版（整份转 DOM 会卡），改按纯文本显示并说明一句；
 *  改文件的差异行也不排版——− / + 是差异记号，排成列表就看不出哪行是删、哪行是加 */
const bigForFormat = computed(() => {
  const ext = props.content?.ext || '';
  return (ext === 'md' || ext === 'json') && rawText.value.length > FORMAT_RENDER_MAX_CHARS;
});

const markdownHtml = computed(() => (bigForFormat.value || isEdit.value ? '' : renderMarkdown(rawText.value)));

const csvTable = computed(() => parseCsvTable(rawText.value));
const csvPage = computed(() => paginate(csvTable.value.rows, 100, page.value).items);
const csvPages = computed(() => paginate(csvTable.value.rows, 100, page.value).pages);
const csvPager = computed(() => csvPagerLabel(page.value, 100, csvTable.value.rows.length));

const jsonData = computed(() => {
  if (bigForFormat.value) {
    return null;
  }
  try {
    return JSON.parse(rawText.value);
  } catch {
    return null;
  }
});

const versions = computed(() => props.versions ?? []);
const shownVersion = computed(() => state.version ?? props.content?.version ?? 0);
const showStepper = computed(() => state.mode === 'saved' && !!props.content && props.content.totalVersions > 1);
const versionIndex = computed(() => versions.value.findIndex((v) => v.version === shownVersion.value));
const prevDisabled = computed(() => versionIndex.value <= 0);
const nextDisabled = computed(() => versionIndex.value < 0 || versionIndex.value >= versions.value.length - 1);
const isOld = computed(() => {
  const c = props.content;
  if (!c) {
    return false;
  }
  return !c.current || (state.version != null && state.version !== c.version);
});
const writtenText = computed(() => relTime(props.content?.writtenAt));

function goVersion(step: number): void {
  const idx = versionIndex.value;
  const next = versions.value[idx + step];
  if (next) {
    emit('version', next.version);
  }
}

// ── Q7=3：右上「⋯」的三个动作 ───────────────────────────────────────────────
function onShowSource(): void {
  menuOpen.value = false;
  showRawMode.value = !showRawMode.value;
}
function onMenuDownload(): void {
  menuOpen.value = false;
  emit('download');
}
function onMenuVersions(): void {
  menuOpen.value = false;
  versionsFor.value = displayPath.value;
  versionsOpen.value = true;
}
function onVersionsClose(): void {
  versionsOpen.value = false;
  versionsFor.value = null;
}
// ── Q5-1：行内「⋯」的两个动作 ─────────────────────────────────────────────
function toggleRowMenu(path: string): void {
  rowMenu.value = rowMenu.value === path ? null : path;
  menuOpen.value = false;
}
/** 行内「历史版本」：先切到那个文件，再开版本弹窗（弹窗里展示的是当前文件的历史） */
function onRowVersions(path: string): void {
  rowMenu.value = null;
  versionsFor.value = path;
  emit('pick', path);
  versionsOpen.value = true;
}
/** 行内「下载」：直接下那一版（不用先进预览） */
function onRowDownload(path: string): void {
  rowMenu.value = null;
  emit('pick', path);
  // pick 之后 state.path 才算切过去；emitted download 走的是宿主里的「当前文件」
  queueMicrotask(() => emit('download'));
}

// ── 沙箱板 Q1-1（2026-12-17）：文件整理四个操作 + 回收站 30 天可恢复 ─────────────
type OrganizeMode = 'mkdir' | 'rename' | 'move';
interface OrganizeFormState {
  mode: OrganizeMode;
  path: string;
  isDir: boolean;
  value: string;
}
const organizeForm = ref<OrganizeFormState | null>(null);
const organizeError = ref('');
const organizeNotice = ref('');
const organizing = ref(false);
const deleteConfirm = ref<{ path: string; isDir: boolean } | null>(null);
const organizeDisabled = computed(() => props.busy === true || organizing.value);

const trashOpen = ref(false);
const trashItems = ref<WorkspaceTrashItemVo[]>([]);
const trashLoading = ref(false);
const trashLoaded = ref(false);
const trashError = ref('');
const trashNotice = ref('');
const trashNow = ref(Date.now());
let trashSeq = 0;

function applyListVo(vo: WorkspaceFileListVo | null | undefined): void {
  const files = Array.isArray(vo?.files) ? vo.files : [];
  const dirs = Array.isArray(vo?.dirs) ? vo.dirs : [];
  treeDirs.value = dirs;
  filePanel.setFiles(files);
}

function openMkdirForm(): void {
  if (organizeDisabled.value) {
    return;
  }
  rowMenu.value = null;
  deleteConfirm.value = null;
  organizeError.value = '';
  organizeNotice.value = '';
  organizeForm.value = { mode: 'mkdir', path: '', isDir: true, value: '' };
}
function closeOrganizeForm(): void {
  organizeForm.value = null;
  organizeError.value = '';
}
function closeDeleteConfirm(): void {
  deleteConfirm.value = null;
  organizeError.value = '';
}
function onRowRename(path: string, isDir: boolean): void {
  rowMenu.value = null;
  if (organizeDisabled.value) {
    return;
  }
  deleteConfirm.value = null;
  organizeError.value = '';
  organizeNotice.value = '';
  organizeForm.value = { mode: 'rename', path, isDir, value: baseNameOf(path) };
}
function onRowMove(path: string, isDir: boolean): void {
  rowMenu.value = null;
  if (organizeDisabled.value) {
    return;
  }
  deleteConfirm.value = null;
  organizeError.value = '';
  organizeNotice.value = '';
  organizeForm.value = { mode: 'move', path, isDir, value: dirNameOf(path) };
}
function onRowDelete(path: string, isDir: boolean): void {
  rowMenu.value = null;
  if (organizeDisabled.value) {
    return;
  }
  organizeForm.value = null;
  organizeError.value = '';
  organizeNotice.value = '';
  deleteConfirm.value = { path, isDir };
}

/** 目录里子文件跟着改名/移动：原路径逐一记 blockedPaths（对应回合撤回置灰用） */
function markDescendantsRelocated(oldRoot: string, newRoot: string, action: 'rename' | 'move'): void {
  for (const oldChild of descendantPaths(state.files.map((f) => f.path), oldRoot)) {
    filePanel.markFileRelocated(oldChild, newRoot + oldChild.slice(oldRoot.length), action);
  }
}
function markDescendantsDeleted(root: string): void {
  for (const oldChild of descendantPaths(state.files.map((f) => f.path), root)) {
    filePanel.markFileDeleted(oldChild);
  }
}

async function submitOrganizeForm(): Promise<void> {
  const form = organizeForm.value;
  const tid = state.threadId;
  if (!form || !tid || organizeDisabled.value) {
    return;
  }
  organizeError.value = '';
  if (form.mode === 'mkdir') {
    const checked = validateNewFolderPath(form.value);
    if (checked.ok === false) {
      organizeError.value = checked.message;
      return;
    }
    organizing.value = true;
    try {
      const res = await mkdirWorkspaceFolder(tid, checked.path);
      if (state.threadId !== tid) {
        return;
      }
      applyListVo(res);
      organizeForm.value = null;
      organizeNotice.value = `已新建文件夹：${checked.path}`;
    } catch (e) {
      if (state.threadId !== tid) {
        return;
      }
      organizeError.value = organizeErrorMessage(e, '新建文件夹失败，请稍后再试');
    } finally {
      organizing.value = false;
    }
    return;
  }
  if (form.mode === 'rename') {
    const checked = validateRenameName(form.value);
    if (checked.ok === false) {
      organizeError.value = checked.message;
      return;
    }
    if (checked.name === baseNameOf(form.path)) {
      organizeError.value = '新名字和原来一样';
      return;
    }
    const newPath = renamedPath(form.path, checked.name);
    organizing.value = true;
    try {
      const res = await renameWorkspaceFile(tid, form.path, checked.name);
      if (state.threadId !== tid) {
        return;
      }
      filePanel.markFileRelocated(form.path, newPath, 'rename');
      markDescendantsRelocated(form.path, newPath, 'rename');
      applyListVo(res);
      organizeForm.value = null;
      organizeNotice.value = `已改名为：${newPath}`;
    } catch (e) {
      if (state.threadId !== tid) {
        return;
      }
      organizeError.value = organizeErrorMessage(e, '重命名失败，请稍后再试');
    } finally {
      organizing.value = false;
    }
    return;
  }
  const checked = validateMoveTarget(form.path, form.value);
  if (checked.ok === false) {
    organizeError.value = checked.message;
    return;
  }
  organizing.value = true;
  try {
    const res = await moveWorkspaceFile(tid, form.path, checked.targetDir);
    if (state.threadId !== tid) {
      return;
    }
    filePanel.markFileRelocated(form.path, checked.newPath, 'move');
    markDescendantsRelocated(form.path, checked.newPath, 'move');
    applyListVo(res);
    organizeForm.value = null;
    organizeNotice.value = `已移动到：${checked.newPath}`;
  } catch (e) {
    if (state.threadId !== tid) {
      return;
    }
    organizeError.value = organizeErrorMessage(e, '移动失败，请稍后再试');
  } finally {
    organizing.value = false;
  }
}

async function submitDelete(): Promise<void> {
  const target = deleteConfirm.value;
  const tid = state.threadId;
  if (!target || !tid || organizeDisabled.value) {
    return;
  }
  organizeError.value = '';
  organizing.value = true;
  try {
    await deleteWorkspaceFile(tid, target.path);
    if (state.threadId !== tid) {
      return;
    }
    filePanel.markFileDeleted(target.path);
    markDescendantsDeleted(target.path);
    deleteConfirm.value = null;
    const remaining = state.files.filter((f) => !isPathAffectedByDelete(f.path, target.path));
    const affectedPreview = state.mode === 'saved' && !!state.path && isPathAffectedByDelete(state.path, target.path);
    if (affectedPreview) {
      filePanel.openList();
      organizeNotice.value = `「${target.path}」已移入回收站（30 天内可恢复）；当前预览已关闭并回到文件清单`;
    } else {
      organizeNotice.value = `已移入回收站：${target.path}（30 天内可恢复）`;
    }
    filePanel.setFiles(remaining);
    trashLoaded.value = false;
    void loadTrash(true);
    await filePanel.refreshList();
    if (state.threadId === tid) {
      // 合并中的旧清单可能还没包含这次删除：回包再滤一遍，绝不让已删文件留在清单里
      filePanel.setFiles(state.files.filter((f) => !isPathAffectedByDelete(f.path, target.path)));
    }
    await loadTreeDirs();
  } catch (e) {
    if (state.threadId !== tid) {
      return;
    }
    organizeError.value = organizeErrorMessage(e, '删除失败，请稍后再试');
  } finally {
    organizing.value = false;
  }
}

async function loadTrash(quiet = false): Promise<void> {
  const tid = state.threadId;
  if (!tid) {
    return;
  }
  const seq = ++trashSeq;
  if (!quiet) {
    trashLoading.value = true;
    trashError.value = '';
  }
  trashNow.value = Date.now();
  try {
    const rows = await listWorkspaceTrash(tid);
    if (seq !== trashSeq || state.threadId !== tid) {
      return;
    }
    trashItems.value = Array.isArray(rows) ? rows : [];
    trashLoaded.value = true;
    if (!quiet) {
      trashError.value = '';
    }
  } catch (e) {
    if (seq !== trashSeq || state.threadId !== tid) {
      return;
    }
    if (!quiet) {
      trashError.value = organizeErrorMessage(e, '回收站读取失败，请稍后再试');
    }
  } finally {
    if (seq === trashSeq && !quiet) {
      trashLoading.value = false;
    }
  }
}
function toggleTrashView(): void {
  rowMenu.value = null;
  organizeForm.value = null;
  deleteConfirm.value = null;
  organizeError.value = '';
  trashOpen.value = !trashOpen.value;
  if (trashOpen.value) {
    trashNotice.value = '';
    void loadTrash();
  }
}
function onTrashRefreshClick(): void {
  trashNotice.value = '';
  void loadTrash();
}
function trashExpiryLabel(item: WorkspaceTrashItemVo): string {
  return trashExpiryText(item.expiresAt, trashNow.value);
}
function trashRestoreDisabled(item: WorkspaceTrashItemVo): boolean {
  return organizeDisabled.value || isTrashExpired(item.expiresAt, trashNow.value);
}
function trashRestoreTitle(item: WorkspaceTrashItemVo): string {
  if (organizeDisabled.value) {
    return ORGANIZE_BUSY_TITLE;
  }
  if (isTrashExpired(item.expiresAt, trashNow.value)) {
    return '已过期，不能恢复';
  }
  return `恢复到原位置：${item.originalPath}`;
}
async function onRestoreTrash(item: WorkspaceTrashItemVo): Promise<void> {
  const tid = state.threadId;
  if (!tid || organizeDisabled.value || isTrashExpired(item.expiresAt, trashNow.value)) {
    return;
  }
  organizing.value = true;
  trashNotice.value = '';
  trashError.value = '';
  try {
    const res = await restoreWorkspaceTrash(tid, item.trashId);
    if (state.threadId !== tid) {
      return;
    }
    applyListVo(res);
    trashItems.value = trashItems.value.filter((x) => x.trashId !== item.trashId);
    trashNotice.value = `已恢复：${item.originalPath}`;
  } catch (e) {
    if (state.threadId !== tid) {
      return;
    }
    trashError.value = organizeErrorMessage(e, '恢复失败，请稍后再试');
  } finally {
    organizing.value = false;
  }
}

// ── 沙箱板 Q5-3：文件页签顶部小字（与成员状态接口同源；加载中/失败不显示，序号守卫丢迟到回包）──
const sandboxLine = ref<SandboxLineModel | null>(null);
let sandboxSeq = 0;
let sandboxUnmounted = false;
async function refreshSandboxLine(): Promise<void> {
  const tid = state.threadId;
  const seq = ++sandboxSeq;
  try {
    const status = await getSandboxMemberStatus();
    if (sandboxUnmounted || seq !== sandboxSeq || state.threadId !== tid) {
      return;
    }
    sandboxLine.value = sandboxLineModel(status);
  } catch {
    if (sandboxUnmounted || seq !== sandboxSeq || state.threadId !== tid) {
      return;
    }
    sandboxLine.value = null;
  }
}

// ── Q6-1：版本弹窗里的三个动作（弹窗不关，方便连点几版对比）───────────────
function onVersionView(version: number): void {
  emit('version', version);
}
function onVersionRestore(version: number): void {
  emit('version', version);
  emit('restore');
}
function onVersionDownload(version: number): void {
  emit('versionDownload', version);
}

// ── 答案区板 Q1-1 / Q2-1 / Q3-1（2026-12-17）：右栏双页签 + 审查页（回合聚合 / 内嵌 diff）──
const innerTab = ref<'files' | 'review'>('files');
/** WP-E：外层 WorkspaceSidePane 统一画页签条时用 tab prop 受控；单独挂载（既有测试）仍走内部状态 */
const activeTab = computed<'files' | 'review'>({
  get: () => (props.embedded ? (props.tab === 'review' ? 'review' : 'files') : innerTab.value),
  set: (v) => {
    if (props.embedded) {
      emit('update:tab', v);
    } else {
      innerTab.value = v;
    }
  }
});
interface ReviewRowStat {
  status: 'loading' | 'ok' | 'na' | 'error';
  added?: number;
  removed?: number;
  note?: string;
}
type DiffState =
  | { status: 'loading' }
  | { status: 'ok'; preview: Extract<DiffPreview, { status: 'ok' }> }
  | { status: 'na'; reason: string }
  | { status: 'error'; error: string };

const reviewScope = ref<ReviewScope>('current');
const reviewStats = reactive<Record<string, ReviewRowStat>>({});
const reviewFile = ref<{ round: ReviewRound; file: ReviewFileRow } | null>(null);
const diffVersions = ref<WorkspaceFileVersionVo[]>([]);
const diffOld = ref<number | null>(null);
const diffNew = ref<number | null>(null);
const diffState = ref<DiffState>({ status: 'loading' });
let diffSeq = 0;

const reviewRounds = computed<ReviewRound[]>(() => collectReviewRounds(props.turns ?? []));
const reviewTotalCount = computed(() => reviewFileCount(reviewRounds.value));
const currentReviewCount = computed(() => currentReviewFileCount(reviewRounds.value));
const currentRound = computed<ReviewRound | null>(() => reviewRounds.value.find((r) => r.current) ?? null);
const allRounds = computed<ReviewRound[]>(() => reviewRoundsFor(reviewRounds.value, 'all'));
const visibleReviewRounds = computed<ReviewRound[]>(() => reviewRoundsFor(reviewRounds.value, reviewScope.value));
const visibleReviewRows = computed<Array<{ round: ReviewRound; file: ReviewFileRow }>>(() => {
  const out: Array<{ round: ReviewRound; file: ReviewFileRow }> = [];
  for (const round of visibleReviewRounds.value) {
    for (const file of round.files) {
      out.push({ round, file });
    }
  }
  return out;
});
const reviewStatsLoading = computed(() =>
  visibleReviewRows.value.some(({ round, file }) => reviewStats[reviewStatKeyFor(round, file)]?.status === 'loading')
);
const showHistoryNote = computed(() => allRounds.value.some((r) => !r.current));
const diffLoading = computed(() => diffState.value.status === 'loading');
const reviewDiffSummaryText = computed(() => {
  const rf = reviewFile.value;
  if (!rf) {
    return '';
  }
  const oldV = diffOld.value;
  const newV = diffNew.value ?? rf.file.lastVersion;
  if (diffState.value.status === 'ok') {
    return formatDiffSummary(oldV, newV, diffState.value.preview.added, diffState.value.preview.removed);
  }
  if (diffState.value.status === 'na') {
    return formatDiffSummary(oldV, newV, null, null);
  }
  if (diffState.value.status === 'error') {
    return `${formatDiffVersionPair(oldV, newV)} · 读取失败`;
  }
  return `${formatDiffVersionPair(oldV, newV)} · 计算中…`;
});

function reviewStatKeyFor(round: ReviewRound, file: ReviewFileRow): string {
  return reviewStatKey(state.threadId, round, file);
}
function rowStat(round: ReviewRound, file: ReviewFileRow): ReviewRowStat {
  return reviewStats[reviewStatKeyFor(round, file)] ?? { status: 'loading' };
}
function switchToReview(): void {
  activeTab.value = 'review';
  ensureReviewStats();
}
function setReviewScope(scope: ReviewScope): void {
  reviewScope.value = scope;
  ensureReviewStats();
}
function ensureReviewStats(): void {
  const tid = state.threadId;
  if (!tid || activeTab.value !== 'review') {
    return;
  }
  for (const { round, file } of visibleReviewRows.value) {
    const key = reviewStatKeyFor(round, file);
    if (reviewStats[key]) {
      continue;
    }
    reviewStats[key] = { status: 'loading' };
    void loadReviewRowStat(tid, key, file);
  }
}
function putRowStat(tid: string, key: string, stat: ReviewRowStat): void {
  if (state.threadId === tid) {
    reviewStats[key] = stat;
  }
}
async function loadReviewRowStat(tid: string, key: string, file: ReviewFileRow): Promise<void> {
  if (file.versionMissing || file.created === null || file.lastVersion == null) {
    putRowStat(tid, key, { status: 'na', note: '缺少版本号，算不出行差' });
    return;
  }
  if (isBinaryWorkspacePath(file.path)) {
    putRowStat(tid, key, { status: 'na', note: '二进制文件，无法逐行预览' });
    return;
  }
  try {
    const newVersion = file.lastVersion;
    if (file.created === true) {
      if (file.lastLines != null && file.lastLines <= DIFF_MAX_LINES) {
        putRowStat(tid, key, { status: 'ok', added: file.lastLines, removed: 0 });
        return;
      }
      const cur = await getWorkspaceFileContent(tid, file.path, newVersion);
      if (state.threadId !== tid) {
        return;
      }
      const pv = previewLineDiff({
        path: file.path,
        oldText: '',
        newText: cur?.content ?? '',
        created: true,
        newVersion,
        newTruncated: !!cur?.truncated
      });
      putRowStat(
        tid,
        key,
        pv.status === 'ok' ? { status: 'ok', added: pv.added, removed: pv.removed } : { status: 'na', note: pv.reason }
      );
      return;
    }
    const oldVersion = (file.firstVersion ?? 0) - 1;
    if (oldVersion < 1) {
      putRowStat(tid, key, { status: 'na', note: '版本号异常，算不出上一版' });
      return;
    }
    const [prev, cur] = await Promise.all([
      getWorkspaceFileContent(tid, file.path, oldVersion),
      getWorkspaceFileContent(tid, file.path, newVersion)
    ]);
    if (state.threadId !== tid) {
      return;
    }
    const pv = previewLineDiff({
      path: file.path,
      oldText: prev?.content ?? '',
      newText: cur?.content ?? '',
      created: false,
      oldVersion,
      newVersion,
      oldTruncated: !!prev?.truncated,
      newTruncated: !!cur?.truncated
    });
    putRowStat(
      tid,
      key,
      pv.status === 'ok' ? { status: 'ok', added: pv.added, removed: pv.removed } : { status: 'na', note: pv.reason }
    );
  } catch (e) {
    if (state.threadId !== tid) {
      return;
    }
    reviewStats[key] = { status: 'error', note: await fileErrorMessage(e, '读取失败') };
  }
}
function openReviewFile(round: ReviewRound, file: ReviewFileRow): void {
  reviewFile.value = { round, file };
  diffVersions.value = [];
  diffOld.value = null;
  diffNew.value = null;
  diffState.value = { status: 'loading' };
  diffSeq++;
  const seq = diffSeq;
  const tid = state.threadId;
  if (!tid) {
    diffState.value = { status: 'error', error: '没有会话号，读不出改动' };
    return;
  }
  if (file.versionMissing || file.created === null || file.lastVersion == null) {
    diffState.value = { status: 'na', reason: '缺少版本号，无法逐行预览' };
    return;
  }
  if (isBinaryWorkspacePath(file.path)) {
    diffState.value = { status: 'na', reason: '二进制文件，无法逐行预览' };
    return;
  }
  diffNew.value = file.lastVersion;
  if (file.created === true) {
    diffOld.value = null;
  } else if (file.firstVersion != null && file.firstVersion > 1) {
    diffOld.value = file.firstVersion - 1;
  } else {
    diffState.value = { status: 'na', reason: '缺少版本号，无法逐行预览' };
    return;
  }
  void loadReviewDiffVersions(tid, file.path, seq);
  void loadReviewDiff(seq);
}
async function loadReviewDiffVersions(tid: string, path: string, seq: number): Promise<void> {
  try {
    const list = await listWorkspaceFileVersions(tid, path);
    if (seq !== diffSeq || state.threadId !== tid) {
      return;
    }
    diffVersions.value = Array.isArray(list) ? list : [];
  } catch {
    if (seq === diffSeq) {
      diffVersions.value = [];
    }
  }
}
function closeReviewFile(): void {
  diffSeq++;
  reviewFile.value = null;
  diffState.value = { status: 'loading' };
  diffVersions.value = [];
  diffOld.value = null;
  diffNew.value = null;
}
function onDiffOldChange(e: Event): void {
  const v = Number((e.target as HTMLSelectElement).value);
  diffOld.value = v > 0 ? v : null;
  reloadReviewDiff();
}
function onDiffNewChange(e: Event): void {
  const v = Number((e.target as HTMLSelectElement).value);
  if (v > 0) {
    diffNew.value = v;
    reloadReviewDiff();
  }
}
function reloadReviewDiff(): void {
  diffSeq++;
  void loadReviewDiff(diffSeq);
}
async function loadReviewDiff(seq: number): Promise<void> {
  const rf = reviewFile.value;
  const tid = state.threadId;
  if (!rf || !tid) {
    return;
  }
  const file = rf.file;
  const oldV = diffOld.value;
  const newV = diffNew.value ?? file.lastVersion;
  diffState.value = { status: 'loading' };
  if (file.versionMissing || file.created === null || newV == null) {
    diffState.value = { status: 'na', reason: '缺少版本号，无法逐行预览' };
    return;
  }
  if (oldV == null && file.created !== true) {
    diffState.value = { status: 'na', reason: '缺少版本号，无法逐行预览' };
    return;
  }
  if (isBinaryWorkspacePath(file.path)) {
    diffState.value = { status: 'na', reason: '二进制文件，无法逐行预览' };
    return;
  }
  try {
    const [prev, cur] = await Promise.all([
      oldV != null ? getWorkspaceFileContent(tid, file.path, oldV) : Promise.resolve(null),
      getWorkspaceFileContent(tid, file.path, newV)
    ]);
    if (seq !== diffSeq || state.threadId !== tid) {
      return;
    }
    const pv = previewLineDiff({
      path: file.path,
      oldText: oldV != null ? prev?.content ?? '' : '',
      newText: cur?.content ?? '',
      created: oldV == null,
      oldVersion: oldV,
      newVersion: newV,
      oldTruncated: !!prev?.truncated,
      newTruncated: !!cur?.truncated
    });
    diffState.value = pv.status === 'ok' ? { status: 'ok', preview: pv } : { status: 'na', reason: pv.reason };
  } catch (e) {
    if (seq !== diffSeq || state.threadId !== tid) {
      return;
    }
    diffState.value = { status: 'error', error: await fileErrorMessage(e, '内容没读出来，请重试') };
  }
}
function onQuoteRow(path: string): void {
  const file = state.files.find((f) => f.path === path);
  emit('quote', { path, version: file?.version ?? null });
}
function onQuoteReviewRow(file: ReviewFileRow): void {
  emit('quote', { path: file.path, version: file.lastVersion });
}
function onRefreshClick(): void {
  rowMenu.value = null;
  emit('retry');
  void loadTreeDirs();
  void loadDocShapes();
  void refreshSandboxLine();
}
watch(
  () => state.threadId,
  () => {
    activeTab.value = 'files';
    searchQuery.value = '';
    changedOnly.value = false;
    reviewScope.value = 'current';
    closeReviewFile();
    for (const k of Object.keys(reviewStats)) {
      delete reviewStats[k];
    }
    organizeForm.value = null;
    deleteConfirm.value = null;
    organizeError.value = '';
    organizeNotice.value = '';
    organizing.value = false;
    trashOpen.value = false;
    trashItems.value = [];
    trashLoaded.value = false;
    trashLoading.value = false;
    trashError.value = '';
    trashNotice.value = '';
    trashSeq++;
    sandboxLine.value = null;
    void refreshSandboxLine();
    void loadTrash(true);
  }
);
watch(
  () => [activeTab.value, reviewScope.value, state.threadId, reviewRounds.value] as const,
  () => {
    ensureReviewStats();
  },
  { immediate: true }
);
// 沙箱板 Q1-1 / 契约 §1.1：TurnBlock 点「审查」→ filePanel.openReview() 递增 reviewTick。
// immediate 兜住「面板关着时调用、随后才挂载」的场景；模块级 lastHandledReviewTick 防止重复消费。
function applyReviewTick(tick: number): void {
  if (!tick || tick <= lastHandledReviewTick) {
    return;
  }
  lastHandledReviewTick = tick;
  activeTab.value = 'review';
  reviewScope.value = 'current';
  if (reviewFile.value) {
    closeReviewFile();
  }
  ensureReviewStats();
}
watch(() => state.reviewTick, applyReviewTick, { immediate: true });

function openZoom(): void {
  zoomOpen.value = true;
}

// ── Q8-3：图片舞台的字节（带登录态取，不能用 <a href> 直下）──────────────────
function revokeImg(): void {
  if (imgBlobUrl) {
    URL.revokeObjectURL(imgBlobUrl);
    imgBlobUrl = null;
  }
  imgUrl.value = '';
}
function onImgLoad(e: Event): void {
  const img = e.target as HTMLImageElement;
  imgNatural.value = { w: img.naturalWidth, h: img.naturalHeight };
}
async function loadImg(): Promise<void> {
  const mine = imgSeq.begin();
  revokeImg();
  imgError.value = '';
  imgNatural.value = { w: 0, h: 0 };
  if (!isImg.value || !state.threadId || !state.path) {
    return;
  }
  if (imageTooLargeToRender(docBytes.value)) {
    imgError.value = `图片比较大（${formatBytes(docBytes.value ?? 0)}，上限 ${formatBytes(IMAGE_RENDER_MAX_BYTES)}），这里不画了，请下载后查看。`;
    return;
  }
  try {
    const blob = await downloadWorkspaceFile(state.threadId, state.path, state.version ?? null);
    // 拉的过程中又切了版本 / 文件：旧回包整批丢弃——不建 URL，也不许盖掉新一次的「正在读」（回修 W5）
    if (!imgSeq.isCurrent(mine)) {
      return;
    }
    if (blob.size > IMAGE_RENDER_MAX_BYTES) {
      imgError.value = `图片比较大（${formatBytes(blob.size)}），这里不画了，请下载后查看。`;
      return;
    }
    imgBlobUrl = URL.createObjectURL(blob);
    imgUrl.value = imgBlobUrl;
  } catch (e) {
    if (!imgSeq.isCurrent(mine)) {
      return;
    }
    imgError.value = await fileErrorMessage(e, '图片没读出来，请再点一次');
  }
}

// 切文件 / 切版本 / 进图片 → 重取图片字节；离开图片就释放
watch(
  () => [isImg.value, state.threadId, state.path, state.version] as const,
  () => {
    imgFit.value = 'fit';
    if (isImg.value) {
      void loadImg();
    } else {
      revokeImg();
      imgError.value = '';
    }
  },
  { immediate: true }
);
// 点空白处 / Esc 收起「⋯」菜单（行内与预览头一起收）
function onDocClick(): void {
  menuOpen.value = false;
  rowMenu.value = null;
}
function onEsc(e: KeyboardEvent): void {
  if (e.key === 'Escape') {
    menuOpen.value = false;
    rowMenu.value = null;
  }
}
onMounted(() => {
  document.addEventListener('click', onDocClick);
  window.addEventListener('keydown', onEsc);
  sandboxUnmounted = false;
  void refreshSandboxLine();
  if (state.threadId) {
    void loadTrash(true);
  }
});

/** 版本弹窗打开时锁定的那份文件：行内「⋯ → 历史版本」先切文件再开窗，两步在同一 tick 里，
 *  用这个记住「弹窗是给哪份文件开的」，切到别的文件时才把它收起 */
const versionsFor = ref<string | null>(null);

watch(displayPath, () => {
  page.value = 1;
  // 注意：这里不能无条件 versionsOpen = false。行内「⋯ → 历史版本」是「先 emit('pick') 切文件、
  // 紧接着开弹窗」，切文件会让本 watch 在同一 tick 里跑，刚开的弹窗就被这条抹掉（2026-12-07
  // 390 活体实测：点了历史版本只切到预览、弹窗不出现）。只在「切到了另一份文件」时才收起。
  if (versionsOpen.value && versionsFor.value && versionsFor.value !== displayPath.value) {
    versionsOpen.value = false;
    versionsFor.value = null;
  }
  showRawMode.value = false;
  menuOpen.value = false;
  rowMenu.value = null;
});

// ── Q9-1：右栏可拖宽（拖左缘；左移变宽，右移变窄），松手写 localStorage；左右方向键也能调
const resizable = computed(() => props.resizable !== false);
/** 拖宽上限：宿主的真实容器宽减正文最小值；没传就交给 filePanel.setWidth 的通用上限 */
const dragMax = computed(() => (props.maxWidth && props.maxWidth > 0 ? props.maxWidth : Number.POSITIVE_INFINITY));
let gripX = 0;
let gripWidth = 0;
let gripping = false;

function onGripMove(e: PointerEvent): void {
  if (!gripping) {
    return;
  }
  filePanel.setWidth(Math.min(dragMax.value, gripWidth + (gripX - e.clientX)));
}
function onGripUp(): void {
  if (!gripping) {
    return;
  }
  gripping = false;
  filePanel.setResizing(false);
  window.removeEventListener('pointermove', onGripMove);
  // 松手才落盘：拖动过程中的每一次移动不必都写 localStorage
  filePanel.setWidth(state.width, true);
}
function onGripDown(e: PointerEvent): void {
  if (!resizable.value) {
    return;
  }
  gripping = true;
  filePanel.setResizing(true);
  gripX = e.clientX;
  gripWidth = state.width;
  window.addEventListener('pointermove', onGripMove);
  window.addEventListener('pointerup', onGripUp, { once: true });
  e.preventDefault();
}
function onGripKey(e: KeyboardEvent): void {
  if (e.key === 'ArrowLeft') {
    filePanel.setWidth(Math.min(dragMax.value, state.width + 16), true);
    e.preventDefault();
  } else if (e.key === 'ArrowRight') {
    filePanel.setWidth(state.width - 16, true);
    e.preventDefault();
  }
}
onBeforeUnmount(() => {
  window.removeEventListener('pointermove', onGripMove);
  if (gripping) {
    gripping = false;
    filePanel.setResizing(false);
  }
  // 预览页重做（2026-12-07）：这里挂的两条布局级监听与图片 blob 必须收干净
  document.removeEventListener('click', onDocClick);
  window.removeEventListener('keydown', onEsc);
  revokeImg();
  // 沙箱板 Q5-3：卸载后迟到回包一律丢弃
  sandboxUnmounted = true;
  sandboxSeq++;
  trashSeq++;
});
</script>

<script lang="ts">
/** 模块级：记录已被 FilePanel 消费的 reviewTick（宿主 v-if 会卸载本组件；
 *  面板关着时 TurnBlock 调 openReview 递增的 tick，要在重新挂载时也能直达审查页） */
let lastHandledReviewTick = 0;

/** 项目工作区 F7：项目任务文件页签顶部的共享文件标题（无项目名只显示「共享文件」） */
export function sharedFilesTitle(folderName: string | null | undefined, fileCount: number): string {
  const name = (folderName ?? '').trim();
  if (!name) {
    return '共享文件';
  }
  const n = Math.max(0, Math.floor(Number(fileCount) || 0));
  return `共享文件 ${name} · ${n} 个`;
}

export interface FilePanelUploadModel {
  status: 'uploading' | 'failed';
  percent: number;
  currentName: string;
  done: number;
  total: number;
  failures: Array<{ name: string; reason: string }>;
  /** 只有批次已结束（failed）且有失败文件时可重试 */
  canRetry: boolean;
}

interface FolderUploadBatchLike {
  status: string;
  done?: number;
  total?: number;
  percent?: number;
  currentName?: string;
  failures?: Array<{ name?: string; reason?: string }>;
}

/** 项目上传批次视图：uploading / queued（按上传中展示）/ failed；失败列表带原因，可重试 */
export function filePanelUploadModel(batch: FolderUploadBatchLike | null | undefined): FilePanelUploadModel | null {
  if (!batch) {
    return null;
  }
  const status = batch.status === 'queued' ? 'uploading' : batch.status;
  if (status !== 'uploading' && status !== 'failed') {
    return null;
  }
  const failures = (batch.failures ?? []).map((f) => ({
    name: f.name ?? '',
    reason: (f.reason ?? '').trim() || '上传失败'
  }));
  return {
    status,
    percent: Math.max(0, Math.min(100, Math.round(Number(batch.percent) || 0))),
    currentName: batch.currentName ?? '',
    done: Math.max(0, Math.floor(Number(batch.done) || 0)),
    total: Math.max(0, Math.floor(Number(batch.total) || 0)),
    failures,
    canRetry: status === 'failed' && failures.length > 0
  };
}
</script>

<style lang="scss" scoped>
.fp {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  border-left: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-background, var(--app-warm-bg));
  font-size: 13px;
  /* Q9-1：拖宽把手贴左缘，绝对定位要它当参照 */
  position: relative;

  /* WP-E：嵌在 WorkspaceSidePane 里时左缘分隔线由外壳统一画 */
  &.is-embedded {
    border-left: 0;
  }
}
/* 拖宽把手：6px 热区，悬停时把分隔线点深一点；键盘聚焦给一圈弱描边 */
.fp-grip {
  position: absolute;
  left: -3px;
  top: 0;
  bottom: 0;
  width: 7px;
  z-index: 5;
  cursor: col-resize;
  touch-action: none;

  &::after {
    content: '';
    position: absolute;
    left: 3px;
    top: 0;
    bottom: 0;
    width: 1px;
    background: transparent;
  }

  &:hover::after,
  &:focus-visible::after {
    background: var(--dcs-color-primary);
  }

  &:focus-visible {
    outline: 1px solid var(--dcs-color-primary);
    outline-offset: -1px;
  }
}
.fp-head {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  background: linear-gradient(var(--color-card, var(--app-warm-bg-top)), var(--color-background, var(--app-warm-bg)));
}
/* 图标接线板 Q4：▤ 方块字符 → 14px 文稿图标（页签与清单标题共用） */
.fp-ic {
  flex: none;
  width: 14px;
  height: 14px;
  display: block;
}
/* Q1（板上原型 ppBack）：返回文件列表——24px 见方图标按钮，与 ZCode icon-btn 同尺寸 */
.fp-back {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  flex: none;
  padding: 0;
  border: none;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--color-hover, var(--app-warm-hover, rgba(0, 0, 0, 0.05)));
    color: var(--dcs-text-primary);
  }
}
/* Q1（板上原型 ppZoom）：预览头「放大」——触屏热区至少 44px 高（样式验收 2026-12-10） */
.fp-zoom {
  height: 44px;
  min-width: 44px;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  font-size: 12px;
  cursor: pointer;

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-title {
  font-size: 13px;
  color: var(--dcs-text-primary);
  /* 窄档里返回箭头 + 「文件」+ 文件名 + 放大 + ⋯ + 收起 放不下，会把「文件」两字竖排
     （2026-12-07 390 读图抓到）。标题不许折行；再窄就把标题让位给文件名。 */
  white-space: nowrap;
  flex: none;
}
.fp-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  border-radius: 4px;
  padding: 0 4px;
  transition: background-color 0.6s;

  /* 重复点同一个文件：文件名闪一下，告诉你「已经在这个文件上了」 */
  &.is-flash {
    background: var(--el-color-primary-light-8);
    transition: none;
  }
}
.fp-close {
  margin-left: auto;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 12px;
  cursor: pointer;
  flex: none;

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-status {
  padding: 6px 10px;
  font-size: 12px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));

  &.pending {
    color: var(--el-color-warning);
    background: var(--el-color-warning-light-9);
  }
}
.fp-vbar {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.fp-vprev,
.fp-vnext {
  min-width: 44px;
  height: 44px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  border-radius: 4px;
  cursor: pointer;
  color: var(--dcs-text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;

  &:disabled {
    opacity: 1;
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}
.fp-vsep {
  margin: 0 4px;
  opacity: 0.6;
}
/* Q7=3（2026-12-07）：常驻「预览 / 原文」页签已取消，样式一并删（避免留死样式误导后来人） */
.fp-more-wrap {
  position: relative;
  flex: none;
  margin-left: auto;
}
.fp-more {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 22px;
  border: 1px solid transparent;
  background: none;
  border-radius: 4px;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover,
  &[aria-expanded='true'] {
    background: var(--color-card, var(--app-warm-bg-top));
    border-color: var(--color-border, var(--app-warm-border));
    color: var(--dcs-text-primary);
  }
}
/* 「⋯」已经把右侧吃掉，「收起」不再需要 auto 推（两处都是 auto 会把它顶到最右、顺序看着乱） */
.fp-more-wrap ~ .fp-close {
  margin-left: 0;
}
.fp-menu {
  position: absolute;
  top: calc(100% + 4px);
  right: 0;
  z-index: 30;
  min-width: 132px;
  padding: 4px;
  background: var(--color-menu, var(--app-warm-bg-top));
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-md);
  box-shadow: 0 8px 24px rgba(20, 24, 35, 0.14);
}
.fp-mi {
  display: block;
  width: 100%;
  border: none;
  background: none;
  text-align: left;
  padding: 6px 8px;
  border-radius: 4px;
  font-size: 12px;
  color: var(--dcs-text-primary);
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--color-background, var(--app-warm-bg));
  }
  &:disabled {
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}
/* 行内「⋯」：平时隐身，悬停该行或键盘聚焦时才显形（Q5-1） */
.fp-row,
.fp-dirrow {
  position: relative;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));

  /* 行菜单在 .fp-row-more 里（transform 自成层叠上下文）；不抬高当前行时，
     菜单下半截会被后面的行按 DOM 顺序盖住，点「重命名 / 移动 / 删除」会点到下一行 */
  &:hover,
  &:focus-within {
    z-index: 2;
  }

  &:hover .fp-row-more,
  &:focus-within .fp-row-more {
    opacity: 1;
    pointer-events: auto;
  }
}
.fp-row-more {
  position: absolute;
  top: 50%;
  right: 2px;
  transform: translateY(-50%);
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.12s;

  &:focus-within {
    opacity: 1;
    pointer-events: auto;
  }
}
.fp-rowbtn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 20px;
  border: 1px solid transparent;
  background: var(--color-card, var(--app-warm-bg-top));
  border-radius: 4px;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover,
  &[aria-expanded='true'] {
    border-color: var(--color-border, var(--app-warm-border));
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 1px solid var(--el-color-primary);
    outline-offset: -1px;
  }
}
.fp-rowmenu {
  top: calc(50% - 4px);
  right: 22px;
}
/* Q8-3：图片舞台（右栏）——8px 棋盘格（照 ZCode IMAGE_PREVIEW_CHECKERBOARD_CLASS），不套白纸 */
.fp-imgwrap {
  height: 100%;
  min-height: 0;
}
.fp-imgstage {
  height: 100%;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: auto;
  padding: 10px;
  border-radius: 4px;
  cursor: zoom-in;
  background-color: var(--color-background, var(--app-warm-bg));
  background-image:
    linear-gradient(45deg, rgba(20, 24, 35, 0.05) 25%, transparent 25%),
    linear-gradient(-45deg, rgba(20, 24, 35, 0.05) 25%, transparent 25%),
    linear-gradient(45deg, transparent 75%, rgba(20, 24, 35, 0.05) 75%),
    linear-gradient(-45deg, transparent 75%, rgba(20, 24, 35, 0.05) 75%);
  background-position: 0 0, 0 4px, 4px -4px, -4px 0;
  background-size: 8px 8px;

  &.actual {
    display: block;
    cursor: zoom-out;
  }
}
.fp-img {
  max-width: 100%;
  max-height: 100%;
  width: auto;
  height: auto;
  object-fit: contain;
  border-radius: 4px;
  box-shadow: 0 2px 12px rgba(20, 24, 35, 0.12);

  &.actual {
    max-width: none;
    max-height: none;
    box-shadow: none;
  }
}
.fp-img-note {
  margin: 0;
  padding: 12px;
  color: var(--el-color-warning);
  font-size: 12px;
  line-height: 1.7;
}
/* W3c（裁定 10）：压缩包不预览字节——只给一句人话 ＋ 下载按钮；安静边框小标签，不用渐变辉光 */
.fp-zipnote {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--dcs-space-sm);
  margin: auto;
  padding: var(--dcs-space-md);
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: var(--dcs-radius-md);
}
.fp-zipnote-text {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  line-height: 1.7;
}
.fp-body {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 8px 10px 10px;
}
.fp-raw {
  margin: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
  line-height: 1.55;
  color: var(--dcs-text-primary);
}
.fp-trunc {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--el-color-warning);
}
.fp-error {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
}
.fp-loading {
  margin: 0;
  color: var(--dcs-text-secondary);
  font-size: 12px;
}
.fp-retry {
  margin-left: 6px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--el-color-primary);
  border-radius: 4px;
  padding: 1px 8px;
  font-size: 12px;
  cursor: pointer;
}
.fp-md {
  line-height: 1.6;
  overflow-wrap: anywhere;

  :deep(h1) {
    font-size: 20px;
    margin: 4px 0 8px;
  }
  :deep(h2) {
    font-size: 15px;
    margin: 12px 0 6px;
  }
  :deep(table) {
    border-collapse: collapse;
    font-size: 12px;
    margin: 6px 0;
  }
  :deep(th),
  :deep(td) {
    border: 1px solid var(--color-border, var(--app-warm-border));
    padding: 3px 6px;
    text-align: left;
  }
  :deep(pre) {
    background: var(--color-card, var(--app-warm-bg-top));
    border: 1px solid var(--color-border, var(--app-warm-rule));
    border-radius: 4px;
    padding: 6px 8px;
    overflow: auto;
    font-size: 12px;
  }
  :deep(code) {
    font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  }
  :deep(a) {
    color: var(--el-color-primary);
  }
}
.fp-csv {
  border-collapse: collapse;
  width: 100%;
  font-size: 12px;
}
.fp-csv th,
.fp-csv td {
  border: 1px solid var(--color-border, var(--app-warm-border));
  padding: 3px 6px;
  text-align: left;
  white-space: nowrap;
}
.fp-csv th {
  position: sticky;
  top: 0;
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  font-weight: 500;
}
.fp-pager {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  flex-wrap: wrap;
}
.fp-pglabel {
  white-space: nowrap;
}
.fp-pg {
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  border-radius: 4px;
  padding: 0 12px;
  font-size: 12px;
  cursor: pointer;
  min-height: 44px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  white-space: nowrap;
  flex: none;

  &:disabled {
    opacity: 1;
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}
.fp-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-top: 1px solid var(--color-border, var(--app-warm-rule));
  flex-wrap: wrap;
}
.fp-b {
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  border-radius: 4px;
  padding: 3px 8px;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-b-main {
  color: var(--el-color-primary);
  border-color: var(--el-color-primary-light-5);
}
.fp-foot-hint {
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.fp-foot-loc {
  margin-left: auto;
  font-size: 12px;
  color: var(--dcs-text-placeholder);
}
.fp-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 6px;
}
.fp-item {
  display: flex;
  align-items: center;
  /* 空间不够时元信息自动换到第二行（右栏 400px 塞不下「文件名 + 原件只读 + 8 页幻灯片 · 34.3 KB · 第 2 版」，
     原来把文件名挤成「季」「对…」；2026-12-07 读图抓到）。够宽时仍是一行。 */
  flex-wrap: wrap;
  row-gap: 2px;
  gap: 8px;
  width: 100%;
  border: none;
  background: none;
  padding: 7px 6px;
  /* Q5-1：右侧给「⋯」留出 24px，文件名省略号不会压在按钮底下 */
  padding-right: 26px;
  text-align: left;
  cursor: pointer;
  /* 行是 button：不写这几句就用浏览器给按钮的默认字体——主审 2026-12-08 在真页面上量到文件名 / 副标题是
     Arial 13.3333px（字号出了六档、和同栏其它字不是一族）。跟着面板继承字体和字号：13px、同一族字体。
     只继承这两样，行高写死：font 简写会把外层的行高（32px）一起带过来，一行从 33px 涨到 46px、
     手机档从 51px 涨到 80px（同日原生读图抓到；验收脚本现在钉着「一行不超过修字体之前 ＋ 2px」） */
  font-family: inherit;
  font-size: inherit;
  line-height: 18px;

  &:hover {
    background: var(--color-card, var(--app-warm-bg-top));
  }
}
.fp-item-name {
  /* 文件名优先占宽：徽章与元信息都是 flex:none，会把文件名挤成「季」「对…」（2026-12-07 读图抓到）。
     给它 flex:1 1 auto + min-width 才有机会吃掉剩余空间，省略号只在自己真的放不下时出现 */
  flex: 1 1 auto;
  min-width: 6em;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-primary);
}
/* 目录行（R6-1，2026-12-08）：复用 .fp-item 的行与行高（一个字不改），只加箭头列；
   行本体是 button，点行收/展；缩进用行内 padding-left，宽档手机档都适用 */
.fp-dir-arr {
  flex: none;
  width: 14px;
  color: var(--dcs-text-placeholder);
  font-size: 12px;
}
.fp-dir .fp-item-name {
  flex: 0 1 auto;
  font-weight: 500;
}
/* 图标接线板 Q3：目录行橙色文件夹、文件行按后缀的文件图标（16px，不换行） */
.fp-item-ic {
  flex: none;
  width: 16px;
  height: 16px;
  display: block;
  object-fit: contain;
}
/* 写文件总板 v1.2 Q1-2：上传的原件带「原件只读」角标（复制品只读，助手只另存不改它） */
.fp-item-tag {
  flex: none;
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  padding: 0 5px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: 2px;
  color: var(--dcs-text-secondary);
}
/* 写文件总板 v1.2 Q6-1：文档待生成态的说明行（一句话，不渲染全文） */
.fp-docsum {
  margin: 0 0 8px;
  padding: 0 2px;
  color: var(--dcs-text-primary);
  font-size: 13px;
  line-height: 20px;
}
.fp-item-sub {
  /* 元信息不抢宽度：行内容够就留在第一行，不够就整段换到第二行（flex-basis 让它不能压缩成半个词） */
  flex: 0 0 auto;
  margin-left: auto;
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
/* 窄档（手机抽屉 86% 宽）：一行塞不下「文件名 + 原件只读 + 8 页幻灯片 · 34.3 KB · 第 2 版」，
   原来文件名被挤成「季」、「对…」两三个字再被截断（2026-12-07 390 活体读图抓到）。
   改成两行：第一行 文件名 + 只读徽章，第二行 行数/大小/版本；⋯ 放右侧跨两行垂直居中。 */
@media (max-width: 640px) {
  .fp-item {
    flex-wrap: wrap;
    row-gap: 2px;
  }
  .fp-item-name {
    flex: 1 1 auto;
  }
  .fp-item-sub {
    flex: 1 1 100%;
    margin-left: 0;
    order: 3;
  }
  /* 触屏没有悬停：⋯ 常显，否则手机上永远点不到历史版本 / 下载 */
  .fp-row-more {
    opacity: 1;
    pointer-events: auto;
  }
  /* 预览态头上有返回箭头 + 文件名，再塞「文件」两字就把文件名挤没了（390 读图抓到）。
     清单态（没有文件名）仍显示，用来标识这一栏是文件栏。 */
  .fp-title.compact {
    display: none;
  }
}
/* 文档转换进行中的行（设计页第一期）：不可点，只在清单顶部报状态 */
.fp-conv {
  cursor: default;
  flex-wrap: wrap;
}
.fp-conv .fp-item-sub {
  margin-left: 0;
  flex: 1 1 100%;
  padding-left: 0;
}
.fp-item-tag.is-busy {
  color: var(--dcs-color-primary);
  border-color: var(--dcs-color-primary);
}
.fp-item-tag.is-queued {
  color: var(--dcs-color-warning);
  border-color: var(--dcs-color-warning);
}
.fp-item-tag.is-bad {
  color: var(--dcs-color-danger);
  border-color: var(--dcs-color-danger);
}
.fp-conv-actions {
  display: flex;
  gap: 6px;
  flex: 1 1 100%;
}
.fp-conv-b {
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: 2px;
  background: none;
  padding: 0 6px;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-primary);
  cursor: pointer;
}
.fp-empty {
  padding: 10px 6px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}

/* ── 答案区板 Q1-1 / Q2-1 / Q3-1 / Q5-1（2026-12-17）：双页签 + 审查页 + 工具栏 ── */
.fp-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  flex: none;
}
.fp-wtab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  padding: 4px 6px;
  font-size: var(--dcs-font-base);
  color: var(--dcs-text-secondary);
  cursor: pointer;
  white-space: nowrap;

  &.on {
    color: var(--dcs-text-primary);
    font-weight: 600;
    border-bottom-color: var(--dcs-color-primary);
  }

  &:hover {
    color: var(--dcs-text-primary);
  }
}
.fp-wtab-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-text-primary);
  color: var(--dcs-bg-card);
  font-size: var(--dcs-font-xs);
  font-weight: 500;
}
.fp-tools {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 0 6px;
  flex-wrap: wrap;
}
.fp-search {
  flex: 1 1 110px;
  min-width: 0;
  height: 26px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-primary);
  padding: 0 8px;
  font-size: var(--dcs-font-xs);

  &::placeholder {
    color: var(--dcs-text-placeholder);
  }
}
.fp-chg,
.fp-refresh {
  flex: none;
  height: 26px;
  padding: 0 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  cursor: pointer;
  white-space: nowrap;

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-chg.on {
  color: var(--dcs-bg-card);
  background: var(--dcs-text-primary);
  border-color: var(--dcs-text-primary);
}
.fp-filter-note {
  margin: 0 0 6px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.fp-row .fp-item {
  padding-right: 58px;
}
.fp-quote {
  position: absolute;
  top: 50%;
  right: 28px;
  transform: translateY(-50%);
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--el-color-primary);
  border-radius: var(--dcs-radius-sm);
  padding: 1px 6px;
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-rscope {
  display: flex;
  gap: 4px;
  padding: 8px 8px 6px;
  flex: none;
}
.fp-rseg {
  flex: 1;
  min-width: 0;
  height: 28px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  border-radius: var(--dcs-radius-sm);
  cursor: pointer;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;

  &.on {
    background: var(--dcs-bg-fill-light);
    color: var(--dcs-text-primary);
    font-weight: 600;
    border-color: var(--dcs-border-color-light);
  }
}
.fp-rlist {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 0 6px 8px;
}
.fp-rround {
  margin-bottom: 6px;
}
.fp-rround-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.fp-rround-title {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.fp-rround-count {
  margin-left: auto;
  color: var(--dcs-text-secondary);
}
.fp-rrow {
  position: relative;
  display: flex;
  align-items: center;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
}
.fp-rrow-main {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 6px;
  border: none;
  background: none;
  padding: 8px 4px;
  text-align: left;
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  cursor: pointer;
  line-height: 18px;

  &:hover {
    background: var(--color-card, var(--app-warm-bg-top));
  }
}
/* 图标接线板 Q1：去掉 A / M 字母方块，换成 16px 文件类型图标（ZCode 同款，不带字母） */
.fp-rrow-icon {
  flex: none;
  width: 16px;
  height: 16px;
  display: block;
  object-fit: contain;
}
.fp-rrow-path {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fp-rrow-stat {
  flex: none;
  white-space: nowrap;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.fp-num-add {
  color: var(--dcs-color-success);
}
.fp-num-del {
  color: var(--dcs-color-danger);
}
.fp-rrow-arrow {
  flex: none;
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-sm);
}
.fp-rquote {
  flex: none;
  margin-left: 4px;
  margin-right: 2px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--el-color-primary);
  border-radius: var(--dcs-radius-sm);
  padding: 1px 6px;
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-rincomplete {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 8px 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
}
.fp-rtag {
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-xs);
  padding: 0 4px;
  color: var(--dcs-text-secondary);
}
.fp-rmuted {
  color: var(--dcs-text-placeholder);
  font-size: var(--dcs-font-xs);
}
.fp-rfailed {
  margin: 4px 4px 0;
}
.fp-rnote {
  margin: 6px 2px 0;
  padding: 6px 8px;
  border: 1px solid var(--dcs-color-warning);
  background: var(--dcs-color-warning-light-9);
  border-radius: var(--dcs-radius-sm);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.fp-diff {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.fp-rhead {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px 4px;
  min-width: 0;
  flex: none;
}
.fp-rback {
  flex: none;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  border-radius: var(--dcs-radius-sm);
  padding: 2px 8px;
  font-size: var(--dcs-font-xs);
  cursor: pointer;
  white-space: nowrap;

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.fp-rhead-title {
  flex: none;
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-primary);
}
/* 图标接线板 Q2：审查详情顶栏路径前 14px 文件图标（与列表行同款） */
.fp-rhead-ic {
  flex: none;
  width: 14px;
  height: 14px;
  display: block;
  object-fit: contain;
}
.fp-rhead-path {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.fp-diffmeta {
  padding: 2px 10px 6px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
  flex: none;
}
.fp-diffsum {
  overflow-wrap: anywhere;
}
.fp-diffvers {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
  flex: none;
}
.fp-diffsel {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  max-width: 100%;
}
.fp-diffsel select {
  max-width: 100%;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-primary);
  border-radius: var(--dcs-radius-sm);
  font-size: var(--dcs-font-xs);
  padding: 2px 4px;
}
.fp-diffarrow {
  color: var(--dcs-text-placeholder);
}
.fp-diffbody {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 6px 0;
}
.fp-difffoot {
  padding: 6px 10px;
  border-top: 1px solid var(--color-border, var(--app-warm-rule));
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-placeholder);
  flex: none;
}
.fp-drow {
  display: flex;
  align-items: flex-start;
  gap: 4px;
  padding: 0 8px;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: var(--dcs-font-xs);
  line-height: 1.55;

  &.is-add {
    background: var(--dcs-color-success-light-9);
  }

  &.is-del {
    background: var(--dcs-color-danger-light-9);
  }

  &.is-hunk {
    color: var(--dcs-text-secondary);
    background: var(--dcs-bg-fill-light);
    padding-top: 2px;
    padding-bottom: 2px;
  }

  &.is-skip {
    color: var(--dcs-text-placeholder);
    justify-content: center;
    padding-top: 2px;
    padding-bottom: 2px;
  }
}
.fp-dln {
  flex: none;
  width: 26px;
  text-align: right;
  color: var(--dcs-text-placeholder);
  user-select: none;
}
.fp-dmark {
  flex: none;
  width: 10px;
  text-align: center;
  color: var(--dcs-text-secondary);
  user-select: none;
}
.fp-dtext {
  flex: 1;
  min-width: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  color: var(--dcs-text-primary);
}
.fp-dhunk,
.fp-dskip {
  flex: 1;
  min-width: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.fp-diffna,
.fp-diffempty {
  padding: 10px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
}

/* ── 沙箱板 Q1-1 / Q5-3（2026-12-17）：文件整理 + 回收站 + 顶部沙箱小字 ── */
/* 项目工作区 F7：项目任务共享文件标题 + 上传批次进度区（普通任务不渲染） */
.fp-shared {
  flex: none;
  padding: 6px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  background: var(--color-background, var(--app-warm-bg));
  color: var(--dcs-text-secondary);
  font-size: 12px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fp-up {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  background: var(--color-card, var(--app-warm-bg-top));
  font-size: 12px;
  color: var(--dcs-text-regular);
}
.fp-up-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.fp-up-label {
  flex: none;
  color: var(--dcs-text-primary);
  font-variant-numeric: tabular-nums;
}
.fp-up-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
}
.fp-up-retry {
  flex: none;
  padding: 2px 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--el-color-primary);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}
.fp-up-bar {
  height: 2px;
  border-radius: var(--dcs-radius-xs);
  background: var(--dcs-border-color-lighter);
  overflow: hidden;

  i {
    display: block;
    height: 100%;
    background: var(--el-color-primary);
    border-radius: var(--dcs-radius-xs);
    transition: width 0.16s;
  }
}
.fp-up-fails {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.fp-up-fail {
  display: flex;
  gap: 6px;
  min-width: 0;
  color: var(--dcs-color-danger);
}
.fp-up-fname {
  flex: none;
  max-width: 45%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fp-up-freason {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
  color: var(--dcs-text-secondary);
}
.fp-sandbox-line {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  color: var(--dcs-text-secondary);
  flex: none;
  min-width: 0;

  &.is-ok .fp-sandbox-dot {
    background: var(--dcs-color-success);
  }
  &.is-off .fp-sandbox-dot {
    background: var(--dcs-text-placeholder);
  }
}
.fp-sandbox-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}
.fp-sandbox-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fp-organize-btn {
  flex: none;
  height: 26px;
  padding: 0 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  cursor: pointer;
  white-space: nowrap;

  /* 悬停换主色只给未选中的按钮：.on 必须保住反色字（:hover:not(:disabled) 比 .on 更特指，
     zcode 单色主色下打开态「回收站」会变成黑底黑字） */
  &:hover:not(:disabled):not(.on) {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
  &.on {
    color: var(--dcs-bg-card);
    background: var(--dcs-text-primary);
    border-color: var(--dcs-text-primary);
  }
  &:disabled {
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}
.fp-orgform {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0 0 8px;
  padding: 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--app-warm-bg-top));
  font-size: var(--dcs-font-xs);
}
.fp-orglabel,
.fp-deltext {
  margin: 0;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.fp-orginput {
  width: 100%;
  box-sizing: border-box;
  height: 28px;
  padding: 0 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-background, var(--app-warm-bg));
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xs);

  &::placeholder {
    color: var(--dcs-text-placeholder);
  }
  &[aria-invalid='true'] {
    border-color: var(--el-color-danger);
  }
}
.fp-org-error {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.fp-orgactions {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.fp-org-submit,
.fp-del-ok,
.fp-org-cancel,
.fp-del-cancel,
.fp-trash-refresh,
.fp-trash-retry,
.fp-trash-restore {
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xs);
  cursor: pointer;
  white-space: nowrap;

  &:hover:not(:disabled) {
    border-color: var(--el-color-primary-light-5);
    color: var(--el-color-primary);
  }
  &:disabled {
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}
.fp-org-submit,
.fp-del-ok {
  color: var(--el-color-primary);
  border-color: var(--el-color-primary-light-5);
}
.fp-del-ok {
  color: var(--el-color-danger);
  border-color: var(--el-color-danger);
}
.fp-delpath {
  display: inline-block;
  max-width: 100%;
  color: var(--dcs-text-secondary);
  overflow-wrap: anywhere;
}
.fp-org-notice {
  margin: 0 0 6px;
  padding: 5px 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.fp-trash {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 0 0 6px;
  font-size: var(--dcs-font-xs);
}
.fp-trash-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  padding: 2px 2px 4px;
}
.fp-trash-title {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
}
.fp-trash-hint {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  flex: 1 1 auto;
  min-width: 0;
}
.fp-trash-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 6px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  min-width: 0;
}
.fp-trash-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1 1 auto;
}
.fp-trash-name {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.fp-trash-sub {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.fp-trash-exp {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;

  &.expired {
    color: var(--el-color-warning);
  }
}
.fp-trash-restore {
  flex: none;
}
.fp-trash-error {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.fp-dirrow .fp-item {
  padding-right: 30px;
}
</style>
