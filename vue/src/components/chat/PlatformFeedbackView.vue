<template>
  <div class="flex-1 min-w-0 min-h-0 flex flex-col bg-[var(--ws-canvas,#f1f5f9)]/55 h-full overflow-hidden">
    <!-- Top Header -->
    <header class="px-4 py-3 border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] flex flex-wrap items-center justify-between gap-2.5 shrink-0">
      <div class="min-w-0 flex-1">
        <h2 class="text-sm font-bold text-[var(--ws-ink,#0f172a)]">
          {{ isAdmin ? '平台反馈收件箱' : '平台服务通知' }}
        </h2>
        <p class="text-[11.5px] text-slate-500 mt-0.5 line-clamp-1">
          {{ isAdmin ? '集中接收学员、教练、驾校发送的结构化个人反馈，回复后将实时推送至对方通知卡片' : '像微信服务通知一样向平台管理员提交个人化反馈，实时查收官方处理结果与回复' }}
        </p>
      </div>
      <div class="flex items-center gap-2 shrink-0">
        <button
          type="button"
          class="px-2.5 py-1.5 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs font-medium whitespace-nowrap hover:bg-slate-50 cursor-pointer"
          @click="loadList"
        >刷新</button>
        <button
          v-if="!isAdmin"
          type="button"
          data-testid="feedback-open-create-btn"
          class="px-3.5 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold whitespace-nowrap cursor-pointer"
          @click="openCreateDialog"
        >＋ 发起平台反馈</button>
      </div>
    </header>

    <!-- Admin Filter Bar -->
    <div
      v-if="isAdmin"
      class="px-5 py-2.5 border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)]/90 space-y-2 text-xs shrink-0"
    >
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex flex-wrap items-center gap-2">
          <select v-model="filters.role" class="h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent" @change="loadList">
            <option value="ALL">全部角色</option>
            <option value="STUDENT">学员</option>
            <option value="COACH">教练</option>
            <option value="SCHOOL">驾校</option>
          </select>
          <select v-model="filters.urgency" class="h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent" @change="loadList">
            <option value="ALL">全部紧急度</option>
            <option value="URGENT">紧急申诉</option>
            <option value="NORMAL">影响使用</option>
            <option value="INFO">普通建议</option>
          </select>
          <select v-model="filters.status" class="h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent" @change="loadList">
            <option value="ALL">全部状态</option>
            <option value="SUBMITTED">待查看</option>
            <option value="IN_PROGRESS">处理中</option>
            <option value="REPLIED">已回复</option>
            <option value="RESOLVED">已解决</option>
          </select>
        </div>

        <button
          type="button"
          data-testid="feedback-load-clusters-btn"
          class="h-8 px-2.5 rounded-lg border border-indigo-200 dark:border-indigo-800 bg-indigo-50/70 dark:bg-indigo-950/40 text-indigo-700 dark:text-indigo-300 hover:bg-indigo-100/80 dark:hover:bg-indigo-900/50 text-xs font-semibold cursor-pointer disabled:opacity-50"
          :disabled="clustersLoading"
          @click="loadClusters({ manual: true })"
        >
          {{ clustersLoading ? '聚类分析中...' : clusters.length ? '✨ 刷新共性聚类' : '✨ AI 共性聚类' }}
        </button>
      </div>

      <!-- Common Issue Cluster Focus Strip (Admin Only) -->
      <div
        v-if="clusters.length || clustersError || filters.clusterKey"
        data-testid="feedback-cluster-bar"
        class="flex flex-wrap items-center gap-1.5 pt-0.5"
      >
        <span class="text-[11px] font-medium text-slate-500">近 30 天共性聚焦：</span>
        <button
          v-for="c in clusters"
          :key="c.clusterKey"
          type="button"
          :data-testid="`feedback-cluster-chip-${c.clusterKey}`"
          class="inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-medium border cursor-pointer transition-colors"
          :class="filters.clusterKey === c.clusterKey
            ? 'border-indigo-500 bg-indigo-600 text-white'
            : 'border-slate-200 dark:border-slate-700 bg-slate-50 dark:bg-slate-900/60 text-slate-700 dark:text-slate-200 hover:border-indigo-300'"
          @click="toggleClusterFilter(c.clusterKey)"
        >
          <span>{{ c.clusterLabel || c.clusterKey }}</span>
          <span class="opacity-85 tabular-nums">({{ c.openCount ?? c.totalCount ?? 0 }})</span>
          <span
            v-if="Number(c.highUrgencyCount) > 0"
            class="rounded-full px-1 text-[10px] font-semibold"
            :class="filters.clusterKey === c.clusterKey ? 'bg-white/20 text-white' : 'bg-rose-100 text-rose-700 dark:bg-rose-950/70 dark:text-rose-300'"
          >
            高危{{ c.highUrgencyCount }}
          </span>
        </button>
        <button
          v-if="filters.clusterKey"
          type="button"
          data-testid="feedback-cluster-clear-btn"
          class="text-[11px] text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer ml-1"
          @click="clearClusterFilter"
        >
          清除聚类筛选
        </button>
        <span v-if="clustersError" class="text-[11px] text-amber-600 dark:text-amber-400">
          {{ clustersError }}
        </span>
      </div>
    </div>

    <!-- Split Content: Single-pane List <-> Detail under 2xl (1280px friendly), Side-by-side on 2xl+ -->
    <div class="flex-1 min-w-0 min-h-0 flex overflow-hidden">
      <!-- Card Stream -->
      <div
        class="w-full min-w-0 2xl:w-[320px] shrink-0 overflow-y-auto overflow-x-hidden p-4 space-y-3 2xl:border-r border-[var(--ws-border,#e2e8f0)] chat-scroller"
        :class="detail ? 'hidden 2xl:block' : 'block'"
      >
        <div v-if="loading && !items.length" class="py-12 text-center text-xs text-slate-400">加载反馈通知中...</div>
        <div v-else-if="!items.length" class="py-12 text-center text-xs text-slate-400">
          {{ isAdmin ? '当前筛选条件下暂无平台反馈' : '暂无平台反馈通知，点击右上角「发起平台反馈」向管理员反馈意见' }}
        </div>

        <button
          v-for="item in items"
          :key="item.id"
          type="button"
          :data-testid="`feedback-card-${item.id}`"
          class="w-full max-w-full overflow-hidden text-left rounded-2xl border bg-[var(--ws-surface,#ffffff)] p-3.5 shadow-xs transition-all cursor-pointer space-y-2"
          :class="selectedId === item.id
            ? 'border-blue-400 ring-2 ring-blue-100 dark:ring-blue-900/50'
            : 'border-[var(--ws-border,#e2e8f0)] hover:border-blue-300'"
          @click="openDetail(item.id)"
        >
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-1.5 min-w-0">
              <span v-if="item.unread" class="size-2 rounded-full bg-rose-500 shrink-0" aria-label="未读" />
              <span class="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-blue-50 text-blue-700 dark:bg-blue-950/60 dark:text-blue-300 shrink-0">
                {{ item.categoryLabel || item.category }}
              </span>
              <span
                v-if="item.urgency === 'URGENT'"
                class="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-rose-50 text-rose-600 shrink-0"
              >紧急</span>
            </div>
            <span class="rounded-full px-2 py-0.5 text-[10.5px] font-semibold shrink-0" :class="statusClass(item.status)">
              {{ statusLabel(item.status) }}
            </span>
          </div>

          <div class="font-semibold text-[13px] text-[var(--ws-ink,#0f172a)] truncate">{{ item.title }}</div>

          <div v-if="isAdmin" class="flex flex-wrap items-center gap-1.5 text-[11px] text-slate-500">
            <span>{{ item.submitterName }}</span>
            <span>· {{ roleLabel(item.submitterRole) }}</span>
            <span v-if="item.contextSnapshot?.schoolName && item.contextSnapshot.schoolName !== item.submitterName">· {{ item.contextSnapshot.schoolName }}</span>
          </div>

          <div
            v-if="isAdmin && item.aiTriage"
            :data-testid="`feedback-card-triage-${item.id}`"
            class="flex flex-wrap items-center gap-1"
          >
            <span
              class="rounded px-1.5 py-0.5 text-[10px] font-semibold"
              :class="triageSentimentClass(item.aiTriage.sentiment)"
            >
              {{ triageSentimentLabel(item.aiTriage.sentiment) }}
            </span>
            <span
              class="rounded px-1.5 py-0.5 text-[10px] font-semibold"
              :class="triageUrgencyClass(item.aiTriage.aiUrgency)"
            >
              AI:{{ triageUrgencyLabel(item.aiTriage.aiUrgency) }}
            </span>
            <span
              v-if="item.aiTriage.urgencyMismatch"
              class="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300"
            >
              偏离
            </span>
            <span
              v-if="Number(item.aiTriage.similarCount) > 0"
              class="rounded px-1.5 py-0.5 text-[10px] font-medium bg-indigo-50 text-indigo-700 dark:bg-indigo-950/60 dark:text-indigo-300 tabular-nums"
            >
              同簇 {{ item.aiTriage.similarCount }}
            </span>
          </div>

          <p class="text-xs text-slate-600 dark:text-slate-300 line-clamp-2">{{ item.contentPreview }}</p>

          <div
            v-if="item.latestReplyPreview"
            class="rounded-lg bg-slate-50 dark:bg-slate-900/60 px-2.5 py-1.5 text-[11.5px] text-slate-600 dark:text-slate-300 border-l-2 border-blue-500 truncate"
          >
            最新回复：{{ item.latestReplyPreview }}
          </div>

          <div class="text-[10.5px] text-slate-400 flex justify-between">
            <span>单号 #{{ item.id }}</span>
            <span>{{ String(item.createTime || '').slice(0, 16) }}</span>
          </div>
        </button>
      </div>

      <!-- Detail & Reply Thread -->
      <div
        class="flex-1 min-w-0 flex-col bg-[var(--ws-surface,#ffffff)]"
        :class="detail ? 'flex' : 'hidden 2xl:flex'"
      >
        <div v-if="!detail" class="flex-1 grid place-items-center text-xs text-slate-400">
          请选择左侧一条平台反馈通知查看详情与处理记录
        </div>

        <template v-else>
          <div class="p-4 border-b border-[var(--ws-border,#e2e8f0)] space-y-2 shrink-0">
            <button
              type="button"
              data-testid="feedback-mobile-back"
              class="2xl:hidden inline-flex items-center gap-1 text-xs font-semibold text-blue-600 hover:underline cursor-pointer mb-0.5"
              @click="closeDetailMobile"
            >
              ← 返回反馈列表
            </button>
            <div class="flex flex-wrap items-start justify-between gap-2.5">
              <div class="min-w-0 flex-1">
                <div class="flex flex-wrap items-center gap-2">
                  <span class="rounded px-2 py-0.5 text-[11px] font-semibold whitespace-nowrap bg-blue-50 text-blue-700">{{ detail.categoryLabel }}</span>
                  <span class="rounded-full px-2.5 py-0.5 text-[11px] font-semibold whitespace-nowrap" :class="statusClass(detail.status)">
                    {{ statusLabel(detail.status) }}
                  </span>
                </div>
                <h3 class="text-base font-bold mt-2 break-words">{{ detail.title }}</h3>
              </div>
              <button
                v-if="detail.status !== 'RESOLVED'"
                type="button"
                class="px-3 py-1.5 rounded-lg border border-emerald-300 text-emerald-700 hover:bg-emerald-50 text-xs font-semibold whitespace-nowrap cursor-pointer shrink-0"
                @click="handleResolve"
              >✓ 标记已解决</button>
            </div>

            <!-- Personalized Redacted Profile Context Snapshot -->
            <div v-if="detail.contextSnapshot && Object.keys(detail.contextSnapshot).length" class="flex flex-wrap gap-2 text-[11px] text-slate-600 dark:text-slate-300 bg-slate-50 dark:bg-slate-900/50 rounded-xl px-3 py-2">
              <span>提交人：<strong>{{ detail.submitterName }}</strong>（{{ roleLabel(detail.submitterRole) }}）</span>
              <span v-if="detail.contextSnapshot.schoolName">所属驾校：<strong>{{ detail.contextSnapshot.schoolName }}</strong></span>
              <span v-if="detail.contextSnapshot.learningStage">学车阶段：<strong>科{{ detail.contextSnapshot.learningStage }}</strong></span>
              <span v-if="detail.contextSnapshot.specialty">擅长科目：<strong>{{ detail.contextSnapshot.specialty }}</strong></span>
              <span v-if="detail.contextSnapshot.city">所在城市：<strong>{{ detail.contextSnapshot.city }}</strong></span>
            </div>

            <p class="text-[13px] leading-relaxed whitespace-pre-wrap text-[var(--ws-ink,#0f172a)] pt-1">
              {{ detail.content }}
            </p>
          </div>

          <!-- Official Replies & Follow-ups -->
          <div class="flex-1 min-h-0 overflow-y-auto p-5 space-y-3 chat-scroller">
            <FeedbackAiTriagePanel
              v-if="isAdmin"
              :triage="detail.aiTriage || null"
              :feedback-id="detail.id"
              :loading="triageLoading"
              :error="triageError"
              :cooldown-remaining="triageCooldownRemaining"
              @retriage="handleReTriage"
              @select-feedback="openDetail"
              @filter-cluster="toggleClusterFilter"
            />

            <div v-if="!detail.replies?.length" class="py-6 text-center text-xs text-slate-400">
              {{ isAdmin ? '尚未回复，请在下方发送官方处理通知' : '平台管理员已收到通知，正在处理中' }}
            </div>

            <div
              v-for="r in detail.replies"
              :key="r.id"
              class="rounded-2xl p-3.5 border text-xs space-y-1.5"
              :class="r.senderRole === 'ADMIN'
                ? 'bg-blue-50/70 dark:bg-blue-950/30 border-blue-200 dark:border-blue-900'
                : 'bg-slate-50 dark:bg-slate-900/50 border-slate-200 dark:border-slate-800'"
            >
              <div class="flex items-center justify-between text-[11px]">
                <span class="font-bold" :class="r.senderRole === 'ADMIN' ? 'text-blue-700 dark:text-blue-300' : 'text-slate-700 dark:text-slate-200'">
                  {{ r.senderRole === 'ADMIN' ? '🛡️ 平台官方回复' : `${r.senderName}（补充说明）` }}
                </span>
                <span class="text-slate-400">{{ String(r.createTime || '').slice(0, 16) }}</span>
              </div>
              <p class="text-[13px] leading-relaxed whitespace-pre-wrap">{{ r.content }}</p>
            </div>
          </div>

          <!-- Reply Box -->
          <div class="p-4 border-t border-[var(--ws-border,#e2e8f0)] space-y-2 shrink-0">
            <div v-if="isAdmin" class="flex flex-wrap items-center justify-between gap-2 text-xs">
              <div class="flex items-center gap-2">
                <span class="text-slate-500">回复后流转状态：</span>
                <select
                  v-model="replyTargetStatus"
                  data-testid="feedback-reply-status-select"
                  class="h-7 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2 bg-transparent"
                >
                  <option value="REPLIED">已回复</option>
                  <option value="IN_PROGRESS">处理中</option>
                  <option value="RESOLVED">已解决</option>
                </select>
              </div>

              <div class="flex flex-wrap items-center gap-1.5">
                <div class="inline-flex items-center rounded-lg border border-[var(--ws-border,#e2e8f0)] p-0.5 text-[11px]">
                  <button
                    v-for="tone in REPLY_TONES"
                    :key="tone.value"
                    type="button"
                    :data-testid="`feedback-ai-tone-${tone.value}`"
                    class="px-2 py-0.5 rounded-md cursor-pointer transition-colors"
                    :class="replyDraftTone === tone.value
                      ? 'bg-indigo-600 text-white font-semibold'
                      : 'text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800'"
                    @click="selectReplyTone(tone.value)"
                  >
                    {{ tone.label }}
                  </button>
                </div>

                <button
                  type="button"
                  data-testid="feedback-ai-reply-btn"
                  class="h-7 px-2.5 rounded-lg border border-indigo-200 dark:border-indigo-800 bg-indigo-50/70 dark:bg-indigo-950/40 text-indigo-700 dark:text-indigo-300 hover:bg-indigo-100 dark:hover:bg-indigo-900/50 text-xs font-semibold cursor-pointer disabled:opacity-50"
                  :disabled="replyDraftLoading || !detail?.id"
                  @click="handleGenerateReplyDraft()"
                >
                  {{ replyDraftLoading ? 'AI 拟稿中...' : '✨ AI 拟官方回复' }}
                </button>
              </div>
            </div>

            <!-- AI Reply Draft Preview Panel (Admin Only, Never Auto-Sends) -->
            <div
              v-if="isAdmin && replyDraftOpen"
              data-testid="feedback-ai-reply-panel"
              role="region"
              aria-label="AI 官方回复草稿"
              class="rounded-xl border border-indigo-200 dark:border-indigo-900/60 bg-indigo-50/45 dark:bg-indigo-950/25 p-3 space-y-2 text-xs max-h-[210px] overflow-y-auto chat-scroller"
            >
              <div class="flex items-center justify-between gap-2">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-semibold text-indigo-700 dark:text-indigo-300">✨ AI 官方回复草稿</span>
                  <span
                    v-if="replyDraft?.source"
                    class="rounded px-1.5 py-0.5 text-[10px] font-medium bg-white/80 dark:bg-slate-900/70 border border-indigo-200 dark:border-indigo-800 text-indigo-700 dark:text-indigo-300"
                  >
                    {{ replyDraft.source === 'LLM' ? 'AI 生成' : '规则模板' }}
                  </span>
                  <span
                    v-if="replyDraft?.suggestedStatus"
                    data-testid="feedback-ai-reply-suggested-status"
                    class="rounded-full px-2 py-0.5 text-[10.5px] font-semibold"
                    :class="statusClass(replyDraft.suggestedStatus)"
                  >
                    建议状态：{{ statusLabel(replyDraft.suggestedStatus) }}
                  </span>
                </div>
                <button
                  type="button"
                  data-testid="feedback-ai-reply-close"
                  class="text-slate-400 hover:text-slate-700 dark:hover:text-slate-200 cursor-pointer text-[11px]"
                  @click="resetReplyDraftState"
                >
                  收起
                </button>
              </div>

              <div v-if="replyDraftLoading" class="py-1.5 text-slate-500">
                正在结合脱敏工单上下文与平台规范生成官方回复草稿...
              </div>
              <div
                v-else-if="replyDraftError"
                data-testid="feedback-ai-reply-error"
                class="text-rose-600 dark:text-rose-300"
              >
                {{ replyDraftError }}
              </div>
              <template v-else-if="replyDraft">
                <p
                  data-testid="feedback-ai-reply-text"
                  class="rounded-lg bg-white/90 dark:bg-slate-900/75 border border-indigo-100 dark:border-indigo-900/50 p-2.5 text-[12.5px] leading-relaxed whitespace-pre-wrap text-[var(--ws-ink,#0f172a)]"
                >
                  {{ replyDraft.draftText }}
                </p>

                <div v-if="replyDraft.checkPoints?.length" data-testid="feedback-ai-reply-checkpoints" class="space-y-1">
                  <div class="text-[11px] font-semibold text-slate-600 dark:text-slate-300">发送前建议核查清单：</div>
                  <ul class="space-y-0.5 text-[11px] text-slate-600 dark:text-slate-300">
                    <li v-for="(cp, idx) in replyDraft.checkPoints" :key="idx">• {{ cp }}</li>
                  </ul>
                </div>

                <div v-if="replyDraft.ragEvidence?.length" data-testid="feedback-ai-reply-rag" class="flex flex-wrap items-center gap-1">
                  <span class="text-[10.5px] text-slate-500">参考依据：</span>
                  <span
                    v-for="(doc, idx) in replyDraft.ragEvidence"
                    :key="idx"
                    class="rounded-full bg-blue-50 dark:bg-blue-950/50 border border-blue-200 dark:border-blue-800 px-2 py-0.5 text-[10.5px] text-blue-700 dark:text-blue-300"
                  >
                    {{ doc }}
                  </span>
                </div>

                <div class="flex items-center justify-end gap-2 pt-1">
                  <span class="text-[10.5px] text-slate-500">仅填入下方输入框供您审校，绝不自动发送</span>
                  <button
                    type="button"
                    data-testid="feedback-ai-reply-apply"
                    class="px-3 py-1 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold cursor-pointer"
                    @click="applyReplyDraft"
                  >
                    填入回复框
                  </button>
                </div>
              </template>
            </div>

            <div class="flex items-end gap-2">
              <textarea
                v-model="replyContent"
                data-testid="feedback-reply-input"
                rows="2"
                :placeholder="isAdmin ? '输入官方回复通知，将实时推送给提交人...' : '如需补充说明请在此输入，提交后将再次通知管理员...'"
                class="flex-1 resize-none rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] px-3 py-2 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
              />
              <button
                type="button"
                data-testid="feedback-send-reply-btn"
                class="h-10 px-4 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold disabled:opacity-50 cursor-pointer shrink-0"
                :disabled="!replyContent.trim() || replying"
                @click="handleSendReply"
              >{{ isAdmin ? '发送官方回复' : '提交补充' }}</button>
            </div>
          </div>
        </template>
      </div>
    </div>

    <!-- Create Personalized Feedback Modal -->
    <div
      v-if="createOpen"
      class="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/45 p-4"
      role="dialog"
      aria-modal="true"
      aria-label="发起平台个人化反馈"
      @click.self="createOpen = false"
    >
      <div class="w-full max-w-lg rounded-2xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shadow-2xl overflow-hidden">
        <div class="px-5 py-3.5 border-b border-[var(--ws-border,#e2e8f0)] flex items-center justify-between">
          <h3 class="text-sm font-bold">发起平台个人化反馈通知</h3>
          <button type="button" class="text-slate-400 hover:text-slate-700 cursor-pointer" @click="createOpen = false">✕</button>
        </div>
        <div class="p-5 space-y-3.5 text-xs">
          <div class="grid grid-cols-2 gap-3">
            <label class="space-y-1 block">
              <span class="font-semibold text-slate-600">反馈分类</span>
              <select v-model="form.category" class="w-full h-9 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2.5 bg-transparent">
                <option v-for="c in categories" :key="c.code" :value="c.code">{{ c.label }}</option>
              </select>
            </label>
            <label class="space-y-1 block">
              <span class="font-semibold text-slate-600">紧急程度</span>
              <select v-model="form.urgency" class="w-full h-9 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2.5 bg-transparent">
                <option value="INFO">普通建议</option>
                <option value="NORMAL">影响使用</option>
                <option value="URGENT">紧急申诉</option>
              </select>
            </label>
          </div>
          <label class="space-y-1 block">
            <span class="font-semibold text-slate-600">反馈标题</span>
            <input
              v-model="form.title"
              type="text"
              maxlength="100"
              placeholder="一句话概括您遇到的问题或建议"
              class="w-full h-9 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-3 outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
            />
          </label>
          <label class="space-y-1 block">
            <span class="font-semibold text-slate-600">详细描述（系统将自动附带您的脱敏角色与驾校信息）</span>
            <textarea
              v-model="form.content"
              rows="4"
              maxlength="1000"
              placeholder="请详细描述具体场景、问题细节或诉求..."
              class="w-full rounded-lg border border-[var(--ws-border,#e2e8f0)] p-3 outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
            />
          </label>
        </div>
        <div class="px-5 py-3.5 border-t border-[var(--ws-border,#e2e8f0)] flex justify-end gap-2">
          <button type="button" class="px-3.5 py-1.5 rounded-lg border text-xs cursor-pointer" @click="createOpen = false">取消</button>
          <button
            type="button"
            class="px-4 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold disabled:opacity-50 cursor-pointer"
            :disabled="!form.title.trim() || !form.content.trim() || submitting"
            @click="submitFeedback"
          >{{ submitting ? '提交中...' : '发送反馈通知' }}</button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  feedbackAddReply,
  feedbackCategories,
  feedbackDetail,
  feedbackListAdmin,
  feedbackListMine,
  feedbackResolve,
  feedbackSubmit,
} from '@/api/feedback'
import { useUserStore } from '@/stores/user'
import { useChatStore } from '@/stores/chat'
import FeedbackAiTriagePanel from './FeedbackAiTriagePanel.vue'

const props = defineProps({
  initialFeedbackId: { type: Number, default: null },
})

const REPLY_TONES = [
  { value: 'OFFICIAL', label: '规范官方' },
  { value: 'EMPATHETIC', label: '温和安抚' },
  { value: 'CONCISE', label: '简明高效' },
]

const VALID_REPLY_STATUSES = new Set(['REPLIED', 'IN_PROGRESS', 'RESOLVED'])

const userStore = useUserStore()
const chatStore = useChatStore()

const isAdmin = computed(() => String(userStore.user?.roleCode || '').toUpperCase() === 'ADMIN')

const loading = ref(false)
const items = ref([])
const selectedId = ref(null)
const detail = ref(null)
const categories = ref([])
const createOpen = ref(false)
const submitting = ref(false)
const replying = ref(false)
const replyContent = ref('')
const replyTargetStatus = ref('REPLIED')

const clusters = ref([])
const clustersLoading = ref(false)
const clustersError = ref('')
const triageLoading = ref(false)
const triageError = ref('')
const triageCooldownRemaining = ref(0)

const replyDraftOpen = ref(false)
const replyDraftTone = ref('OFFICIAL')
const replyDraftLoading = ref(false)
const replyDraftError = ref('')
const replyDraft = ref(null)

const filters = reactive({ role: 'ALL', urgency: 'ALL', status: 'ALL', clusterKey: '' })
const form = reactive({ category: '', urgency: 'NORMAL', title: '', content: '' })

let disposed = false
let listReqSeq = 0
let detailReqSeq = 0
let clusterReqSeq = 0
let triageReqSeq = 0
let replyDraftReqSeq = 0
let clustersAutoTriggered = false
let copilotModulePromise = null
let triageCooldownTimer = null
const triageCooldownDeadlineById = new Map()

async function loadCopilotApi() {
  if (!isAdmin.value) return null
  try {
    if (!copilotModulePromise) {
      copilotModulePromise = import('@/api/copilot')
    }
    const mod = await copilotModulePromise
    return mod && typeof mod === 'object' ? mod : null
  } catch {
    copilotModulePromise = null
    return null
  }
}

function stopTriageCooldownTimer() {
  if (triageCooldownTimer !== null) {
    globalThis.clearInterval(triageCooldownTimer)
    triageCooldownTimer = null
  }
}

function syncTriageCooldown(feedbackId) {
  stopTriageCooldownTimer()
  if (feedbackId == null) {
    triageCooldownRemaining.value = 0
    return
  }
  const deadline = triageCooldownDeadlineById.get(feedbackId) || 0
  const tick = () => {
    const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    triageCooldownRemaining.value = left
    if (left <= 0) {
      triageCooldownDeadlineById.delete(feedbackId)
      stopTriageCooldownTimer()
    }
  }
  tick()
  if (triageCooldownRemaining.value > 0) {
    triageCooldownTimer = globalThis.setInterval(tick, 1000)
  }
}

function recordTriageCooldown(feedbackId, seconds) {
  const sec = Math.max(0, Math.ceil(Number(seconds) || 0))
  if (feedbackId == null || sec <= 0) return
  triageCooldownDeadlineById.set(feedbackId, Date.now() + sec * 1000)
  if (selectedId.value === feedbackId) {
    syncTriageCooldown(feedbackId)
  }
}

function resetReplyDraftState() {
  replyDraftReqSeq += 1
  replyDraftOpen.value = false
  replyDraftLoading.value = false
  replyDraftError.value = ''
  replyDraft.value = null
}

function closeDetailMobile() {
  detailReqSeq += 1
  triageReqSeq += 1
  triageLoading.value = false
  triageError.value = ''
  stopTriageCooldownTimer()
  triageCooldownRemaining.value = 0
  resetReplyDraftState()
  detail.value = null
  selectedId.value = null
}

onMounted(async () => {
  disposed = false
  if (!isAdmin.value) {
    try {
      const cats = await feedbackCategories()
      if (!disposed) {
        categories.value = Array.isArray(cats) ? cats : []
        if (categories.value.length) form.category = categories.value[0].code
      }
    } catch {
      // ignore
    }
  }
  await loadList()
  if (disposed) return
  if (props.initialFeedbackId) {
    await openDetail(props.initialFeedbackId)
  } else if (items.value.length) {
    await openDetail(items.value[0].id)
  }
})

onActivated(() => {
  if (isAdmin.value) {
    syncTriageCooldown(selectedId.value)
  }
})

onDeactivated(() => {
  stopTriageCooldownTimer()
})

onBeforeUnmount(() => {
  disposed = true
  listReqSeq += 1
  detailReqSeq += 1
  clusterReqSeq += 1
  triageReqSeq += 1
  replyDraftReqSeq += 1
  stopTriageCooldownTimer()
})

watch(() => props.initialFeedbackId, (id) => {
  if (id) void openDetail(id)
})

watch(() => chatStore.latestFeedbackNotify, () => {
  void loadList()
  if (selectedId.value) void openDetail(selectedId.value)
})

async function loadList() {
  const seq = ++listReqSeq
  loading.value = true
  try {
    let res
    if (isAdmin.value) {
      const params = {
        role: filters.role,
        urgency: filters.urgency,
        status: filters.status,
        current: 1,
        size: 30,
      }
      if (filters.clusterKey) {
        params.clusterKey = filters.clusterKey
      }
      res = await feedbackListAdmin(params)
    } else {
      res = await feedbackListMine({ current: 1, size: 30 })
    }
    if (disposed || seq !== listReqSeq) return
    items.value = Array.isArray(res?.records) ? res.records : []
    if (isAdmin.value && !clustersAutoTriggered && items.value.some((it) => it && it.aiTriage)) {
      clustersAutoTriggered = true
      void loadClusters({ manual: false })
    }
  } catch {
    if (!disposed && seq === listReqSeq) {
      items.value = []
    }
  } finally {
    if (!disposed && seq === listReqSeq) {
      loading.value = false
    }
  }
}

async function loadClusters({ manual = false } = {}) {
  if (!isAdmin.value) return
  const seq = ++clusterReqSeq
  clustersLoading.value = true
  if (manual) clustersError.value = ''
  try {
    const mod = await loadCopilotApi()
    if (!mod || typeof mod.feedbackAiClusters !== 'function') {
      if (manual && !disposed && seq === clusterReqSeq) {
        clustersError.value = '暂无法加载共性聚类'
      }
      return
    }
    const list = await mod.feedbackAiClusters({ days: 30, limit: 6 }, { silentError: true })
    if (disposed || seq !== clusterReqSeq) return
    clusters.value = Array.isArray(list) ? list : []
    clustersError.value = ''
  } catch (err) {
    if (disposed || seq !== clusterReqSeq) return
    if (manual) {
      clustersError.value = err?.displayMessage || err?.message || '共性聚类加载失败，请稍后重试'
    }
  } finally {
    if (!disposed && seq === clusterReqSeq) {
      clustersLoading.value = false
    }
  }
}

function toggleClusterFilter(clusterKey) {
  if (!isAdmin.value || !clusterKey) return
  filters.clusterKey = filters.clusterKey === clusterKey ? '' : clusterKey
  void loadList()
}

function clearClusterFilter() {
  if (!isAdmin.value) return
  filters.clusterKey = ''
  void loadList()
}

async function openDetail(id) {
  if (id == null) return
  const prevId = selectedId.value
  const switched = id !== prevId
  selectedId.value = id
  if (switched) {
    replyContent.value = ''
    replyTargetStatus.value = 'REPLIED'
    resetReplyDraftState()
    triageError.value = ''
    triageLoading.value = false
    triageReqSeq += 1
    syncTriageCooldown(id)
  }

  const seq = ++detailReqSeq
  try {
    const res = await feedbackDetail(id)
    if (disposed || seq !== detailReqSeq || selectedId.value !== id) return
    detail.value = res
    if (isAdmin.value && Number(res?.aiTriage?.cooldownRemainingSeconds) > 0) {
      recordTriageCooldown(id, res.aiTriage.cooldownRemainingSeconds)
    }
    items.value = items.value.map((it) => (it.id === id ? { ...it, unread: false } : it))
    void chatStore.refreshFeedbackUnread()
  } catch {
    if (!disposed && seq === detailReqSeq && selectedId.value === id) {
      detail.value = null
    }
  }
}

async function handleReTriage() {
  if (!isAdmin.value || !detail.value?.id || triageLoading.value || triageCooldownRemaining.value > 0) return
  const targetId = detail.value.id
  const seq = ++triageReqSeq
  triageLoading.value = true
  triageError.value = ''
  try {
    const mod = await loadCopilotApi()
    if (!mod || typeof mod.feedbackAiTriage !== 'function') {
      if (!disposed && seq === triageReqSeq && selectedId.value === targetId) {
        triageError.value = 'AI 分诊服务暂不可用'
      }
      return
    }
    const res = await mod.feedbackAiTriage(targetId, { forceRefresh: true }, { silentError: true })
    if (disposed || seq !== triageReqSeq || selectedId.value !== targetId) return
    if (res && typeof res === 'object') {
      if (detail.value && detail.value.id === targetId) {
        detail.value = { ...detail.value, aiTriage: res }
      }
      items.value = items.value.map((it) =>
        it.id === targetId
          ? {
              ...it,
              aiTriage: {
                ...res,
                similarFeedbacks: [],
              },
            }
          : it,
      )
      if (Number(res.cooldownRemainingSeconds) > 0) {
        recordTriageCooldown(targetId, res.cooldownRemainingSeconds)
      }
      void loadClusters({ manual: false })
    }
  } catch (err) {
    if (!disposed && seq === triageReqSeq && selectedId.value === targetId) {
      triageError.value = err?.displayMessage || err?.message || 'AI 分诊失败，请稍后重试'
    }
  } finally {
    if (!disposed && seq === triageReqSeq) {
      triageLoading.value = false
    }
  }
}

function selectReplyTone(tone) {
  if (!isAdmin.value) return
  replyDraftTone.value = tone
  if (replyDraftOpen.value && detail.value?.id) {
    void handleGenerateReplyDraft(tone)
  }
}

async function handleGenerateReplyDraft(toneOverride) {
  if (!isAdmin.value || !detail.value?.id) return
  if (toneOverride) {
    replyDraftTone.value = toneOverride
  }
  const targetId = detail.value.id
  const seq = ++replyDraftReqSeq
  replyDraftOpen.value = true
  replyDraftLoading.value = true
  replyDraftError.value = ''
  try {
    const mod = await loadCopilotApi()
    if (!mod || typeof mod.feedbackAiReplyDraft !== 'function') {
      if (!disposed && seq === replyDraftReqSeq && selectedId.value === targetId) {
        replyDraftError.value = 'AI 回复草稿服务暂不可用'
      }
      return
    }
    const res = await mod.feedbackAiReplyDraft(
      targetId,
      { tone: replyDraftTone.value },
      { silentError: true },
    )
    if (disposed || seq !== replyDraftReqSeq || selectedId.value !== targetId) return
    replyDraft.value = res && typeof res === 'object' ? res : null
  } catch (err) {
    if (!disposed && seq === replyDraftReqSeq && selectedId.value === targetId) {
      replyDraftError.value = err?.displayMessage || err?.message || 'AI 拟稿失败，请稍后重试'
    }
  } finally {
    if (!disposed && seq === replyDraftReqSeq) {
      replyDraftLoading.value = false
    }
  }
}

function applyReplyDraft() {
  if (!isAdmin.value || !replyDraft.value?.draftText) return
  replyContent.value = replyDraft.value.draftText
  if (VALID_REPLY_STATUSES.has(replyDraft.value.suggestedStatus)) {
    replyTargetStatus.value = replyDraft.value.suggestedStatus
  }
}

function openCreateDialog() {
  form.title = ''
  form.content = ''
  form.urgency = 'NORMAL'
  if (categories.value.length && !form.category) form.category = categories.value[0].code
  createOpen.value = true
}

async function submitFeedback() {
  submitting.value = true
  try {
    const created = await feedbackSubmit({ ...form })
    createOpen.value = false
    ElMessage.success('反馈通知已发送至平台管理员')
    await loadList()
    if (created?.id) await openDetail(created.id)
  } catch {
    // Handled by interceptor
  } finally {
    submitting.value = false
  }
}

async function handleSendReply() {
  if (!detail.value?.id || !replyContent.value.trim()) return
  replying.value = true
  try {
    detail.value = await feedbackAddReply(detail.value.id, {
      content: replyContent.value.trim(),
      targetStatus: isAdmin.value ? replyTargetStatus.value : null,
    })
    replyContent.value = ''
    resetReplyDraftState()
    ElMessage.success(isAdmin.value ? '官方回复通知已发送' : '补充说明已提交')
    await loadList()
  } catch {
    // Handled by interceptor
  } finally {
    replying.value = false
  }
}

async function handleResolve() {
  if (!detail.value?.id) return
  try {
    detail.value = await feedbackResolve(detail.value.id)
    ElMessage.success('已标记为已解决')
    await loadList()
  } catch {
    // Handled by interceptor
  }
}

function roleLabel(role) {
  return { STUDENT: '学员', COACH: '教练', SCHOOL: '驾校', ADMIN: '管理员' }[role] || role || ''
}

function statusLabel(status) {
  return { SUBMITTED: '待查看', IN_PROGRESS: '处理中', REPLIED: '已回复', RESOLVED: '已解决' }[status] || status
}

function statusClass(status) {
  if (status === 'RESOLVED') return 'bg-emerald-50 text-emerald-700'
  if (status === 'REPLIED') return 'bg-blue-50 text-blue-700'
  if (status === 'IN_PROGRESS') return 'bg-amber-50 text-amber-700'
  return 'bg-slate-100 text-slate-600'
}

function triageSentimentLabel(sentiment) {
  return (
    { POSITIVE: '正向', NEUTRAL: '中性', FRUSTRATED: '不满', ANGRY: '愤怒' }[sentiment] ||
    sentiment ||
    ''
  )
}

function triageSentimentClass(sentiment) {
  if (sentiment === 'ANGRY') return 'bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300'
  if (sentiment === 'FRUSTRATED') return 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
  if (sentiment === 'POSITIVE') return 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
  return 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'
}

function triageUrgencyLabel(urgency) {
  return { LOW: '低', MEDIUM: '中', HIGH: '高', CRITICAL: '危急' }[urgency] || urgency || ''
}

function triageUrgencyClass(urgency) {
  if (urgency === 'CRITICAL') return 'bg-rose-600 text-white'
  if (urgency === 'HIGH') return 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
  if (urgency === 'MEDIUM') return 'bg-blue-100 text-blue-700 dark:bg-blue-950/60 dark:text-blue-300'
  return 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'
}
</script>
