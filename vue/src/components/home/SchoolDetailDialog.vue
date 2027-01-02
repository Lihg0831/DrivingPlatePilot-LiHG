<template>
  <el-dialog
    :model-value="detailVisible"
    title="驾校详情"
    :width="dialogWidth"
    class="school-detail-dialog"
    append-to-body
    @close="emit('close-detail')"
  >
    <div v-if="detailLoading">正在加载详情...</div>
    <div v-else-if="detailError" class="state-error">
      {{ detailError }}
      <button type="button" class="text-button" data-testid="retry-school-detail" @click="emit('retry-detail')">重试</button>
    </div>
    <div v-else-if="schoolDetail" class="detail-content">
      <div class="detail-hero">
        <div>
          <p class="detail-kicker">入驻驾校公示</p>
          <h3>{{ schoolDetail.name }}</h3>
          <p>{{ schoolDetail.shortName || '驾校信息' }} · {{ schoolDetail.city || '城市待补充' }}</p>
        </div>
        <div class="detail-score">
          <span class="rating-stars" aria-hidden="true" :style="starStyle(schoolDetail.ratingAvg)">★★★★★</span>
          <strong>{{ formatRating(schoolDetail.ratingAvg) }}</strong>
          <small>{{ schoolDetail.ratingCount ?? 0 }} 条评价</small>
          <button
            v-if="schoolDetail.id"
            type="button"
            class="detail-inquire-btn"
            data-testid="school-detail-inquire-btn"
            @click="emit('inquire-school', { schoolId: schoolDetail.id, coachId: null })"
          >
            在线咨询驾校
          </button>
        </div>
      </div>
      <div class="detail-grid">
        <div><span>备案号</span><strong>{{ schoolDetail.licenseNo || '—' }}</strong></div>
        <div><span>工作时间</span><strong>{{ schoolDetail.workHours || '—' }}</strong></div>
        <div class="detail-wide"><span>地址</span><strong>{{ schoolDetail.address || '—' }}</strong></div>
        <div><span>电话</span><strong>{{ schoolDetail.contactPhone || schoolDetail.phone || '—' }}</strong></div>
        <div><span>邮箱</span><strong>{{ schoolDetail.contactEmail || schoolDetail.email || '—' }}</strong></div>
      </div>
      <div class="detail-prices">
        <div><span>C1 价格</span><strong>{{ formatPrice(schoolDetail.priceC1) }}</strong></div>
        <div><span>C2 价格</span><strong>{{ formatPrice(schoolDetail.priceC2) }}</strong></div>
      </div>
      <div
        v-if="detailInsightLoading || detailInsight"
        class="detail-insight-section"
        data-testid="school-detail-insight"
      >
        <ReviewInsightCard
          :insight="detailInsight"
          :loading="detailInsightLoading"
          mode="full"
          title="AI 口碑多维洞察"
          :refreshable="false"
        />
      </div>
      <div class="coach-section">
        <h4>教练团队</h4>
        <div v-if="schoolDetail.coaches?.length" class="coach-grid">
          <div v-for="coach in schoolDetail.coaches" :key="coach.coachId || coach.id" class="coach-card">
            <strong>{{ coach.coachName || coach.nickname || coach.name || coach.username || '未命名教练' }}</strong>
            <span>{{ coach.specialty || '综合教学' }}</span>
            <small><span class="rating-stars" aria-hidden="true" :style="starStyle(coach.ratingAvg)">★★★★★</span> {{ formatRating(coach.ratingAvg) }} 分 · {{ coach.ratingCount ?? 0 }} 条评价</small>
            <button
              v-if="schoolDetail.id && (coach.coachId || coach.id)"
              type="button"
              class="inquire-btn coach-card-inquire-btn"
              :data-testid="`school-detail-coach-inquire-${coach.coachId || coach.id}`"
              @click="emit('inquire-school', { schoolId: schoolDetail.id, coachId: coach.coachId || coach.id })"
            >
              咨询报班
            </button>
          </div>
        </div>
        <p v-else class="detail-muted">暂无教练信息</p>
      </div>
    </div>
  </el-dialog>
</template>

<script setup>
import ReviewInsightCard from '@/components/review/ReviewInsightCard.vue'

defineProps({
  detailVisible: Boolean,
  detailLoading: Boolean,
  detailError: { type: String, default: '' },
  schoolDetail: { type: Object, default: null },
  detailInsight: { type: Object, default: null },
  detailInsightLoading: Boolean,
  dialogWidth: { type: String, default: 'min(92vw, 680px)' },
})

const emit = defineEmits(['close-detail', 'retry-detail', 'inquire-school'])

function formatRating(value) {
  const number = Number(value)
  return Number.isFinite(number) ? number.toFixed(1) : '暂无'
}

function starStyle(value) {
  const n = Number(value)
  const percent = Number.isFinite(n) ? (Math.max(0, Math.min(5, n)) / 5) * 100 : 0
  return {
    background: `linear-gradient(90deg, #d97706 ${percent}%, #e2e8f0 ${percent}%)`,
    WebkitBackgroundClip: 'text',
    color: 'transparent',
  }
}

function formatPrice(value) {
  return value == null || value === '' ? '—' : `¥${value}`
}
</script>

<style scoped>
.text-button {
  min-block-size: 30px;
  padding: 0 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
}

.state-error {
  padding: 16px 0;
  color: var(--hp-danger, #dc2626);
}

.state-error .text-button {
  margin-inline-start: 12px;
}

.rating-stars {
  display: inline-block;
  color: var(--hp-warning-star, #d97706);
  letter-spacing: 1px;
  font-size: 13px;
}

.detail-content { color: #334155; }
.detail-content p { margin: 8px 0; }
.detail-content h3 { margin-top: 0; }
.detail-content h4 { margin-bottom: 6px; }

.detail-hero {
  display: flex;
  justify-content: space-between;
  gap: 20px;
  padding: 18px 20px;
  border: 1px solid #e5e7eb;
  border-radius: 14px;
  background: #f8fafc;
}

.detail-kicker {
  margin: 0 0 6px;
  color: #2563eb;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.06em;
}

.detail-hero h3 {
  margin: 0;
  color: #0f172a;
  font-size: 22px;
  font-weight: 800;
}

.detail-hero p:last-child {
  margin: 6px 0 0;
  color: #64748b;
}

.detail-score {
  min-inline-size: 136px;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  text-align: end;
}

.detail-score .rating-stars { display: block; font-size: 18px; }
.detail-score strong { display: block; color: #0f172a; font-size: 24px; font-weight: 800; line-height: 1.1; }
.detail-score small { display: block; color: #64748b; }

.detail-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-block-start: 14px;
}

.detail-grid > div,
.detail-prices > div {
  display: grid;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #ffffff;
}

.detail-grid span,
.detail-prices span,
.coach-card span { color: #64748b; font-size: 12px; }

.detail-grid strong,
.detail-prices strong { color: #0f172a; overflow-wrap: anywhere; }

.detail-wide { grid-column: 1 / -1; }

.detail-prices {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-block-start: 10px;
}

.detail-prices > div {
  background: #eff6ff;
  border-color: #bfdbfe;
}

.detail-prices strong {
  color: #1d4ed8;
  font-size: 18px;
  font-weight: 800;
}

.coach-section { margin-block-start: 18px; }
.coach-section h4 { margin: 0 0 10px; color: #0f172a; font-weight: 700; }

.coach-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.coach-card {
  display: grid;
  gap: 5px;
  padding: 14px;
  border: 1px solid #e5e7eb;
  border-radius: 12px;
  background: #f8fafc;
}

.coach-card strong { color: #0f172a; }
.coach-card small { color: #475569; }
.detail-muted { color: #64748b; }

.inquire-btn {
  flex-shrink: 0;
  padding: 5px 10px;
  border: 1px solid #bfdbfe;
  border-radius: 8px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.inquire-btn:hover {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
}

.detail-inquire-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  margin-top: 8px;
  padding: 6px 12px;
  border: 1px solid #2563eb;
  border-radius: 8px;
  background: #2563eb;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.detail-inquire-btn:hover { background: #1d4ed8; }
.coach-card-inquire-btn { margin-top: 6px; align-self: flex-start; }
.detail-insight-section { margin-block-start: 16px; }

@media (max-width: 640px) {
  .detail-hero,
  .detail-grid,
  .detail-prices,
  .coach-grid { grid-template-columns: 1fr; }
  .detail-hero { display: grid; }
  .detail-score { align-items: flex-start; text-align: start; }
  .detail-wide { grid-column: auto; }
}
</style>
