<script setup lang="ts">
import { computed } from 'vue'
import { RouterView, useRoute } from 'vue-router'
import AuthLayout from '@/layouts/AuthLayout.vue'
import MainLayout from '@/layouts/MainLayout.vue'

const route = useRoute()

/** 公开页（如分享页）不套任何登录/导航布局，直接渲染路由内容 */
const isPublic = computed(() => route.meta.layout === 'public')

const layout = computed(() => {
  return route.meta.layout === 'auth' ? AuthLayout : MainLayout
})
</script>

<template>
  <RouterView v-if="isPublic" />
  <component :is="layout" v-else />
</template>
