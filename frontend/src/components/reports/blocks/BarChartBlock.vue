<script setup lang="ts">
import ReportChart from '../ReportChart.vue'

defineProps<{
  config: Record<string, unknown>
  data: Record<string, unknown>
  editable: boolean
}>()
</script>

<template>
  <div class="rounded-lg border border-neutral-200 bg-white p-4">
    <p class="mb-3 text-sm font-medium text-neutral-700">柱状图</p>
    <ReportChart type="bar" :config="config" :data="data" />
  </div>
</template>
