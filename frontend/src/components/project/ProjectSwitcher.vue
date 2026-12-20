<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { useUserStore } from '@/stores/user'
import { FolderIcon, ChevronDownIcon } from '@heroicons/vue/24/outline'

const router = useRouter()
const projectStore = useProjectStore()
const userStore = useUserStore()
const open = ref(false)

function toggle() {
  open.value = !open.value
}

function selectProject(id: number) {
  const project = projectStore.projectList.find((p) => p.id === id)
  if (project) {
    projectStore.switchProject(project)
    router.push(`/projects/${id}`)
  }
  open.value = false
}

onMounted(async () => {
  if (userStore.isLoggedIn && projectStore.projectList.length === 0) {
    try {
      await projectStore.fetchList({ size: 8 })
    } catch {
      // 401/403 已由全局拦截器处理
    }
  }
})
</script>

<template>
  <div class="relative" :class="{ 'z-50': open }">
    <button
      type="button"
      class="flex items-center gap-2 h-8 px-2.5 text-xs font-medium rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] text-neutral-700 dark:text-neutral-200 hover:bg-[color:var(--color-surface-muted)] transition-colors"
      @click="toggle"
    >
      <FolderIcon class="w-3.5 h-3.5 text-brand-600 dark:text-brand-400 flex-shrink-0" />
      <span v-if="projectStore.currentProject" class="max-w-[140px] truncate">
        {{ projectStore.currentProject.name }}
      </span>
      <span v-else class="text-neutral-400">快速切换项目</span>
      <ChevronDownIcon class="w-3.5 h-3.5 text-neutral-400 transition-transform" :class="{ 'rotate-180': open }" />
    </button>

    <div
      v-if="open"
      class="absolute right-0 top-full mt-1.5 w-64 bg-[color:var(--color-surface-elevated)] rounded-xl shadow-overlay border border-[color:var(--color-border)] py-1.5 z-50 animate-fade-in"
    >
      <div class="px-3 py-1.5 text-[11px] font-medium text-neutral-400 uppercase tracking-wider">最近项目</div>
      <div class="max-h-60 overflow-y-auto px-1">
        <button
          v-for="project in projectStore.projectList"
          :key="project.id"
          type="button"
          :class="[
            'w-full text-left px-2.5 py-2 rounded-lg text-xs transition-colors',
            projectStore.currentProject?.id === project.id
              ? 'bg-brand-50 text-brand-700 dark:bg-brand-500/15 dark:text-brand-300 font-medium'
              : 'text-neutral-700 dark:text-neutral-200 hover:bg-[color:var(--color-surface-muted)]',
          ]"
          @click="selectProject(project.id)"
        >
          <div class="truncate">{{ project.name }}</div>
          <div class="text-[11px] text-neutral-400 mt-0.5 truncate">
            {{ project.industry }} · {{ project.keywords?.length || 0 }} 关键词
          </div>
        </button>
      </div>
      <div v-if="projectStore.projectList.length === 0" class="px-3 py-4 text-center text-xs text-neutral-400">
        暂无项目，请先创建
      </div>
      <div class="border-t border-[color:var(--color-border)] mt-1 pt-1 px-1">
        <button
          type="button"
          class="w-full text-left px-2.5 py-1.5 rounded-lg text-xs font-medium text-brand-600 dark:text-brand-400 hover:bg-brand-50 dark:hover:bg-brand-500/10 transition-colors"
          @click="router.push('/projects'); open = false"
        >
          管理全部项目 →
        </button>
      </div>
    </div>

    <div v-if="open" class="fixed inset-0 z-40" @click="open = false" />
  </div>
</template>
