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
    case 'lg':   return 'p-6 sm:p-7'
    default:     return 'p-5'
  }
})
</script>

<template>
  <component
    :is="as"
    :class="[
      'relative rounded-xl bg-[color:var(--color-surface)] border border-[color:var(--color-border)] shadow-card',
      'dark:shadow-[inset_0_1px_0_rgba(255,255,255,0.04)]',
      hoverable && 'transition-[transform,box-shadow,border-color] duration-200 ease-out hover:shadow-card-hover hover:-translate-y-0.5 hover:border-brand-300 dark:hover:border-brand-400/40 cursor-pointer',
      paddingClass,
    ]"
  >
    <div
      v-if="highlight"
      class="absolute top-0 inset-x-0 h-0.5 rounded-t-xl bg-brand-gradient"
    />
    <slot />
  </component>
</template>
