<template>
  <div
    class="chat-biz-card rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] text-[var(--ws-ink,#0f172a)] shadow-xs overflow-hidden max-w-[300px]"
    :data-card-type="msgType"
  >
    <!-- 1. 驾校/教练来源咨询卡 -->
    <template v-if="msgType === 'CARD_SCHOOL_INQUIRY'">
      <div class="px-3 py-2 bg-blue-50/90 dark:bg-blue-950/40 border-b border-blue-100 dark:border-blue-900/50 flex items-center justify-between gap-2">
        <span class="text-[11px] font-semibold text-blue-700 dark:text-blue-300">🏫 驾校招生咨询卡</span>
        <span v-if="payload.city" class="text-[11px] text-slate-500">{{ payload.city }}</span>
      </div>
      <div class="p-3 space-y-1.5 text-xs">
        <div class="font-semibold text-sm">{{ payload.schoolName || '公开驾校' }}</div>
        <div v-if="payload.coachName" class="inline-flex items-center gap-1 rounded-md bg-amber-50 dark:bg-amber-950/40 px-2 py-0.5 text-[11px] font-medium text-amber-800 dark:text-amber-200">
          <span>来自 {{ payload.coachName }} 主页咨询</span>
          <span v-if="payload.coachSpecialty">· {{ payload.coachSpecialty }}</span>
        </div>
        <div class="flex flex-wrap gap-2 pt-0.5 text-[11px] text-slate-600 dark:text-slate-300">
          <span v-if="payload.priceC1">C1 参考价 <strong class="text-blue-600 dark:text-blue-400">¥{{ payload.priceC1 }}</strong></span>
          <span v-if="payload.priceC2">C2 参考价 <strong class="text-blue-600 dark:text-blue-400">¥{{ payload.priceC2 }}</strong></span>
        </div>
        <div v-if="payload.workHours" class="text-[11px] text-slate-500">营业时间：{{ payload.workHours }}</div>
      </div>
    </template>

    <!-- 2. 错题求助卡 -->
    <template v-else-if="msgType === 'CARD_WRONG_QUESTION'">
      <div class="px-3 py-2 bg-rose-50/90 dark:bg-rose-950/40 border-b border-rose-100 dark:border-rose-900/50 flex items-center justify-between gap-2">
        <span class="text-[11px] font-semibold text-rose-700 dark:text-rose-300">📘 错题求助 · {{ payload.subjectLabel || '科一' }}</span>
        <span class="text-[11px] text-slate-500">{{ payload.typeLabel || '单选' }}</span>
      </div>
      <div class="p-3 space-y-2 text-xs">
        <div class="text-[11px] text-slate-500">章节：{{ payload.chapter || '综合题' }}</div>
        <p class="font-medium leading-relaxed text-[12.5px] whitespace-pre-wrap">{{ payload.title }}</p>
        <div class="flex flex-wrap items-center gap-3 pt-0.5">
          <button
            type="button"
            class="text-[11px] font-medium text-blue-600 dark:text-blue-400 hover:underline cursor-pointer"
            @click="expanded = !expanded"
          >
            {{ expanded ? '收起选项与解析' : '展开选项与参考解析' }}
          </button>
          <button
            v-if="canQuote"
            type="button"
            data-testid="card-wrong-question-quote-btn"
            class="text-[11px] font-medium text-rose-600 dark:text-rose-400 hover:underline cursor-pointer"
            @click="$emit('quote-card')"
          >
            ↩ 引用该题回复
          </button>
        </div>
        <div v-if="expanded" class="space-y-1 pt-1 border-t border-slate-100 dark:border-slate-800 text-[11.5px] text-slate-600 dark:text-slate-300">
          <div v-if="payload.optionA">A. {{ payload.optionA }}</div>
          <div v-if="payload.optionB">B. {{ payload.optionB }}</div>
          <div v-if="payload.optionC">C. {{ payload.optionC }}</div>
          <div v-if="payload.optionD">D. {{ payload.optionD }}</div>
          <div class="pt-1 font-semibold text-emerald-700 dark:text-emerald-400">标准答案：{{ payload.answer }}</div>
          <div v-if="payload.analysis" class="text-slate-500 leading-relaxed">解析：{{ payload.analysis }}</div>
        </div>
      </div>
    </template>

    <!-- 3. 练车预约卡 -->
    <template v-else-if="msgType === 'CARD_APPOINTMENT'">
      <div class="px-3 py-2 bg-emerald-50/90 dark:bg-emerald-950/40 border-b border-emerald-100 dark:border-emerald-900/50 flex items-center justify-between gap-2">
        <span class="text-[11px] font-semibold text-emerald-700 dark:text-emerald-300">📅 练车预约卡</span>
        <span class="rounded px-1.5 py-0.5 text-[10px] font-semibold bg-white/80 dark:bg-slate-800 text-emerald-700 dark:text-emerald-300">
          {{ payload.statusLabel || payload.status }}
        </span>
      </div>
      <div class="p-3 space-y-1.5 text-xs">
        <div class="font-semibold text-sm">{{ payload.subjectLabel || '科目二' }} · {{ payload.appointmentTime }}</div>
        <div class="text-[11px] text-slate-600 dark:text-slate-300">
          教练：{{ payload.coachName }} · 学员：{{ payload.studentName }}
        </div>
        <div v-if="payload.remark" class="text-[11px] text-slate-500">备注：{{ payload.remark }}</div>
        <button
          type="button"
          class="mt-1 inline-flex items-center text-[11px] font-semibold text-blue-600 dark:text-blue-400 hover:underline cursor-pointer"
          @click="$emit('open-appointment', payload)"
        >
          前往练车预约页查看 →
        </button>
      </div>
    </template>

    <!-- 4. 快捷报名邀请卡 -->
    <template v-else-if="msgType === 'CARD_ENROLL_INVITE'">
      <div class="px-3 py-2 bg-indigo-50/90 dark:bg-indigo-950/40 border-b border-indigo-100 dark:border-indigo-900/50 flex items-center justify-between gap-2">
        <span class="text-[11px] font-semibold text-indigo-700 dark:text-indigo-300">✨ 驾校快捷报名邀请</span>
        <span v-if="payload.city" class="text-[11px] text-slate-500">{{ payload.city }}</span>
      </div>
      <div class="p-3 space-y-2 text-xs">
        <div class="font-semibold text-sm">{{ payload.schoolName }}</div>
        <p class="text-[11.5px] text-slate-600 dark:text-slate-300 leading-relaxed">{{ payload.remark }}</p>
        <div class="flex flex-wrap gap-2 text-[11px]">
          <span v-if="payload.priceC1" class="rounded bg-slate-100 dark:bg-slate-800 px-1.5 py-0.5">C1 ¥{{ payload.priceC1 }}</span>
          <span v-if="payload.priceC2" class="rounded bg-slate-100 dark:bg-slate-800 px-1.5 py-0.5">C2 ¥{{ payload.priceC2 }}</span>
        </div>
        <button
          type="button"
          class="w-full mt-1 rounded-lg bg-blue-600 hover:bg-blue-700 text-white py-1.5 text-xs font-semibold transition-colors cursor-pointer"
          @click="$emit('accept-enroll-invite', payload)"
        >
          立即前往报名本校
        </button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { ref } from 'vue'

defineProps({
  msgType: { type: String, required: true },
  payload: { type: Object, default: () => ({}) },
  canQuote: { type: Boolean, default: false },
})

defineEmits(['open-appointment', 'accept-enroll-invite', 'quote-card'])

const expanded = ref(false)
</script>
