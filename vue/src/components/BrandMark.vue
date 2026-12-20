<template>
  <!--
    「驾考直通车」原创品牌标识：绿通路盾（Express Lane Shield）
    融合中国高速公路绿底路牌盾形、透视双车道白线与破顶向上的琥珀金直通箭头，
    传递「一路绿灯、直通拿证」的品牌辨识度。
    使用 Vue 3.5 useId() 生成每实例唯一渐变 ID，确保同页多实例（顶栏+页脚）不冲突。
  -->
  <svg
    class="brand-mark-icon"
    :width="size"
    :height="size"
    viewBox="0 0 40 40"
    fill="none"
    role="img"
    aria-label="驾考直通车"
    focusable="false"
  >
    <template v-if="variant === 'mono'">
      <path
        d="M7.5 8C7.5 5.79 9.29 4 11.5 4H28.5C30.71 4 32.5 5.79 32.5 8V20.8C32.5 28.4 26.6 33.5 20.9 35.9C20.32 36.15 19.68 36.15 19.1 35.9C13.4 33.5 7.5 28.4 7.5 20.8V8Z"
        fill="currentColor"
        fill-opacity="0.16"
        stroke="currentColor"
        stroke-width="2"
      />
      <path d="M12.6 29.2L17.2 17H18.9L15.9 29.2H12.6Z" fill="currentColor" />
      <path d="M27.4 29.2L22.8 17H21.1L24.1 29.2H27.4Z" fill="currentColor" />
      <rect x="19.15" y="23.8" width="1.7" height="4.8" rx="0.85" fill="currentColor" fill-opacity="0.82" />
      <rect x="19.3" y="18.6" width="1.4" height="3.3" rx="0.7" fill="currentColor" fill-opacity="0.82" />
      <path d="M14.3 15.2L20 9.4L25.7 15.2L23.5 17.2L20 13.5L16.5 17.2L14.3 15.2Z" fill="currentColor" />
    </template>

    <template v-else>
      <defs>
        <linearGradient :id="shieldGradientId" x1="7" y1="4" x2="33" y2="36" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#158f64" />
          <stop offset="100%" stop-color="#0b553b" />
        </linearGradient>
      </defs>
      <path
        d="M7.5 8C7.5 5.79 9.29 4 11.5 4H28.5C30.71 4 32.5 5.79 32.5 8V20.8C32.5 28.4 26.6 33.5 20.9 35.9C20.32 36.15 19.68 36.15 19.1 35.9C13.4 33.5 7.5 28.4 7.5 20.8V8Z"
        :fill="`url(#${shieldGradientId})`"
      />
      <path
        d="M9.5 8.5C9.5 7.12 10.62 6 12 6H28C29.38 6 30.5 7.12 30.5 8.5V20.5C30.5 27.1 25.4 31.6 20 33.8C14.6 31.6 9.5 27.1 9.5 20.5V8.5Z"
        stroke="rgba(255,253,249,0.24)"
        stroke-width="1"
      />
      <path d="M12.6 29.2L17.2 17H18.9L15.9 29.2H12.6Z" fill="#FFFDF9" />
      <path d="M27.4 29.2L22.8 17H21.1L24.1 29.2H27.4Z" fill="#FFFDF9" />
      <rect x="19.15" y="23.8" width="1.7" height="4.8" rx="0.85" fill="#F5B027" />
      <rect x="19.3" y="18.6" width="1.4" height="3.3" rx="0.7" fill="#F5B027" />
      <path d="M14.3 15.2L20 9.4L25.7 15.2L23.5 17.2L20 13.5L16.5 17.2L14.3 15.2Z" fill="#F5B027" />
    </template>
  </svg>
</template>

<script>
let brandMarkGradientSeq = 0
</script>

<script setup>
/**
 * @prop size 图标边长（px）
 * @prop variant 色彩变体：'color' 为原创绿金双色盾，'mono' 为继承 currentColor 的单色高对比变体
 */
defineProps({
  size: { type: [Number, String], default: 28 },
  variant: {
    type: String,
    default: 'color',
    validator: (value) => value === 'color' || value === 'mono',
  },
})

brandMarkGradientSeq += 1
const shieldGradientId = `express-shield-${brandMarkGradientSeq}`
</script>

<style scoped>
.brand-mark-icon {
  display: block;
  flex-shrink: 0;
}
</style>
