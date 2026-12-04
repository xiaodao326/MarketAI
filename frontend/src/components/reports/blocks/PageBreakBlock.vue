<script setup lang="ts">
defineProps<{
  config: Record<string, unknown>
  data: Record<string, unknown>
  editable: boolean
}>()
</script>

<template>
  <div class="flex items-center gap-3 py-3" aria-label="分页标记">
    <div class="flex-1 border-t border-dashed border-neutral-300"></div>
    <span
      class="rounded-full border border-dashed border-neutral-300 px-2 py-0.5 text-[11px] text-neutral-400"
    >
      分页
    </span>
    <div class="flex-1 border-t border-dashed border-neutral-300"></div>
  </div>
</template>
