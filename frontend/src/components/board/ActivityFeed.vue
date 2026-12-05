<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import dayjs from 'dayjs'
import { Cog6ToothIcon, SparklesIcon } from '@heroicons/vue/24/outline'
import type { ActivityLog } from '@/types/board'

const props = withDefaults(
  defineProps<{
    activities: ActivityLog[]
    loading?: boolean
    hasMore?: boolean
    compact?: boolean
    projectId?: number
  }>(),
  { loading: false, hasMore: false, compact: false },
)

const emit = defineEmits<{
  'load-more': []
  select: [entityId: number]
}>()

const router = useRouter()
const scrollEl = ref<HTMLElement | null>(null)
// 是否已发出 load-more，避免滚动事件连续触发重复请求
let requested = false

const ACTION_LABELS: Record<string, string> = {
  created: '创建了任务',
  updated: '更新了任务',
  moved: '移动了任务',
  completed: '完成了任务',
  assigned: '指派了任务',
  commented: '评论了任务',
  deleted: '删除了任务',
  mentioned: '提及了成员',
}

function actionLabel(action: string): string {
  return ACTION_LABELS[action] ?? '执行了操作'
}

function actorName(activity: ActivityLog): string {
  if (activity.actor?.nickname) return activity.actor.nickname
  if (activity.actorType === 'ai') return 'AI'
  if (activity.actorType === 'system') return '系统'
  return '团队成员'
}

function actorInitial(activity: ActivityLog): string {
  const name = actorName(activity)
  return name.charAt(0).toUpperCase() || '?'
}

/** metadata.title 由后端记录，类型不可信，只展示字符串 */
function activityTitle(activity: ActivityLog): string {
  const title = activity.metadata?.title
  return typeof title === 'string' ? title : ''
}

/**
 * 相对时间：使用 dayjs 的 diff，不注册 zh-cn 语言包，
 * 避免影响应用全局 locale。
 */
function relativeTime(value: string): string {
  if (!value) return ''
  const target = dayjs(value)
  if (!target.isValid()) return ''
  const now = dayjs()
  const minutes = now.diff(target, 'minute')
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = now.diff(target, 'hour')
  if (hours < 24) return `${hours} 小时前`
  const days = now.diff(target, 'day')
  if (days < 7) return `${days} 天前`
  return target.format('MM-DD')
}

function isClickable(activity: ActivityLog): boolean {
  if (activity.entityType === 'task' || activity.entityType === 'report') return true
  if (activity.entityType === 'persona' || activity.entityType === 'competitor') {
    return !!props.projectId
  }
  return false
}

function handleClick(activity: ActivityLog): void {
  switch (activity.entityType) {
    case 'task':
      emit('select', activity.entityId)
      break
    case 'report':
      void router.push(`/reports/${activity.entityId}/edit`)
      break
    case 'persona':
      if (props.projectId) void router.push(`/projects/${props.projectId}/personas`)
      break
    case 'competitor':
      if (props.projectId) void router.push(`/projects/${props.projectId}/competitors`)
      break
    default:
      break
  }
}

/** 距底部 48px 内触发加载更多；compact 模式由外层容器滚动，不处理 */
function handleScroll(): void {
  if (props.compact || requested || props.loading || !props.hasMore) return
  const el = scrollEl.value
  if (!el) return
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 48) {
    requested = true
    emit('load-more')
  }
}

// 请求结束（loading 由 true 变 false）后允许下一次触底，防止永久锁死
watch(
  () => [props.loading, props.hasMore, props.activities.length],
  () => {
    if (!props.loading) requested = false
  },
)
</script>

<template>
  <div :class="compact ? '' : 'flex h-full min-h-0 flex-col'">
    <!-- 首次加载骨架 -->
    <div v-if="loading && activities.length === 0" :class="compact ? 'space-y-2' : 'space-y-2 px-4 py-3'">
      <div v-for="i in 3" :key="i" class="flex items-start gap-2.5">
        <div class="ds-skeleton h-7 w-7 flex-shrink-0 rounded-full" />
        <div class="min-w-0 flex-1 space-y-1.5">
          <div class="ds-skeleton h-3.5 w-3/4 rounded" />
          <div class="ds-skeleton h-3 w-1/3 rounded" />
        </div>
      </div>
    </div>

    <!-- 空态 -->
    <p
      v-else-if="activities.length === 0"
      :class="[
        'text-xs text-neutral-400',
        compact ? 'py-1' : 'flex flex-1 items-center justify-center py-12',
      ]"
    >
      暂无活动
    </p>

    <ul
      v-else
      ref="scrollEl"
      :class="[
        compact
          ? 'space-y-2'
          : 'min-h-0 flex-1 space-y-1 overflow-y-auto overscroll-contain px-4 py-3',
      ]"
      @scroll.passive="handleScroll"
    >
      <li v-for="activity in activities" :key="activity.id">
        <button
          type="button"
          :class="[
            'flex w-full items-start gap-2.5 rounded-lg px-2 py-2 text-left transition-colors',
            isClickable(activity)
              ? 'hover:bg-neutral-100 dark:hover:bg-neutral-800/70'
              : 'cursor-default',
          ]"
          @click="handleClick(activity)"
        >
          <!-- actor 图标：user 头像 / ai sparkle / system gear -->
          <img
            v-if="activity.actorType === 'user' && activity.actor?.avatarUrl"
            :src="activity.actor.avatarUrl"
            :alt="actorName(activity)"
            class="mt-0.5 h-7 w-7 flex-shrink-0 rounded-full object-cover"
          />
          <span
            v-else-if="activity.actorType === 'user'"
            class="mt-0.5 flex h-7 w-7 flex-shrink-0 items-center justify-center rounded-full bg-brand-gradient text-[11px] font-semibold text-white"
          >
            {{ actorInitial(activity) }}
          </span>
          <span
            v-else-if="activity.actorType === 'ai'"
            class="mt-0.5 flex h-7 w-7 flex-shrink-0 items-center justify-center rounded-full bg-brand-50 text-brand-600 dark:bg-brand-500/10 dark:text-brand-300"
            title="AI"
          >
            <SparklesIcon class="h-4 w-4" />
          </span>
          <span
            v-else
            class="mt-0.5 flex h-7 w-7 flex-shrink-0 items-center justify-center rounded-full bg-neutral-100 text-neutral-500 dark:bg-neutral-800 dark:text-neutral-400"
            title="系统"
          >
            <Cog6ToothIcon class="h-4 w-4" />
          </span>

          <span class="min-w-0 flex-1">
            <span class="block text-sm leading-snug text-neutral-600 dark:text-neutral-300">
              <span class="font-medium text-neutral-900 dark:text-neutral-100">{{ actorName(activity) }}</span>
              {{ actionLabel(activity.action) }}
              <span
                v-if="activityTitle(activity)"
                class="font-medium text-neutral-800 dark:text-neutral-200"
              >「{{ activityTitle(activity) }}」</span>
            </span>
            <span class="mt-0.5 block text-[11px] text-neutral-400">
              {{ relativeTime(activity.createdAt) }}
            </span>
          </span>
        </button>
      </li>

      <li v-if="loading" class="px-2 py-2 text-center text-[11px] text-neutral-400">加载中…</li>
      <li
        v-else-if="!hasMore && !compact"
        class="px-2 py-2 text-center text-[11px] text-neutral-400"
      >
        没有更多了
      </li>
    </ul>
  </div>
</template>
