<template>
  <template v-for="(seg, i) in segs" :key="i">
    <span v-if="seg.isTime" class="t-red">{{ seg.text }}</span>
    <template v-else>{{ seg.text }}</template>
  </template>
</template>

<script setup>
import { computed } from 'vue'
import { splitByTime } from '../utils/highlightTime.js'

/**
 * 纯文本 → 时间片段自动标红（.t-red：红字 + 加粗，无背景色块）。
 * 只插入行内 <span>，所以父级的 -webkit-line-clamp / white-space:pre-wrap 全部照旧生效。
 */
const props = defineProps({
  text: { type: String, default: '' }
})

const segs = computed(() => splitByTime(props.text))
</script>
