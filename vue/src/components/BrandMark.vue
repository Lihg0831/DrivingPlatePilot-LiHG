<template>
  <!--
    品牌标识：一辆小汽车，替代原先的「驾」字方块。

    为什么要换：顶栏只有一个汉字，既不像 logo 也不表达业务（"驾车/学车"）；
    汽车剪影一眼就能说明"这是驾考/学车产品"，而且与时髦值更高的图形标识一致。
    颜色走 currentColor，因此在浅色顶栏与深色侧栏里都能自动取到合适的对比色。
  -->
  <svg
    class="brand-mark-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    role="img"
    aria-label="驾考一点通"
    focusable="false"
  >
    <path
      fill="currentColor"
      d="M5.6 5.1A2.6 2.6 0 0 1 7.9 3.6h8.2a2.6 2.6 0 0 1 2.3 1.5l1.7 3.7a4 4 0 0 1 .4 1.7v6.1a2 2 0 0 1-2 2h-.7a1 1 0 0 1-1-1v-.6H6.2v.6a1 1 0 0 1-1 1H4.5a2 2 0 0 1-2-2v-6.1a4 4 0 0 1 .4-1.7zM8.6 5.9 7.4 8.2h9.2l-1.2-2.3a.6.6 0 0 0-.5-.3H9.1a.6.6 0 0 0-.5.3M6.6 11.4a1.3 1.3 0 1 0 0 2.6 1.3 1.3 0 0 0 0-2.6m10.8 0a1.3 1.3 0 1 0 0 2.6 1.3 1.3 0 0 0 0-2.6"
    />
  </svg>
</template>

<script setup>
/**
 * @prop size 图标边长（px）。默认 22，适配顶栏/侧栏 30px 的方块容器。
 */
defineProps({
  size: { type: [Number, String], default: 22 },
})
</script>

<style scoped>
.brand-mark-icon {
  display: block;
}
</style>
