<script setup lang="ts">
import { computed } from 'vue'

interface Props {
  padding?: 'none' | 'sm' | 'md' | 'lg'
  hoverable?: boolean
  highlight?: boolean
  as?: string
}

const props = withDefaults(defineProps<Props>(), {
  padding: 'md',
  hoverable: false,
  highlight: false,
  as: 'div',
})

const paddingClass = computed(() => {
  switch (props.padding) {
    case 'none': return ''
    case 'sm':   return 'p-4'
    case 'lg':   return 'p-6'
    default:     return 'p-5'
  }
})
</script>

<template>
  <component
    :is="as"
    :class="[
      'relative rounded-lg bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card',
      hoverable && 'transition-[border-color,box-shadow] duration-150 hover:border-brand-500/70 hover:shadow-card-hover cursor-pointer',
      paddingClass,
    ]"
  >
    <div
      v-if="highlight"
      class="absolute top-0 inset-x-0 h-[2px] rounded-t-lg bg-brand-gradient"
    />
    <slot />
  </component>
</template>
