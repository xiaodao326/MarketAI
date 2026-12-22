<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useProjectStore } from '@/stores/project'
import { FEATURES } from '@/config/features'
import { Menu, MenuButton, MenuItem, MenuItems } from '@headlessui/vue'
import {
  FolderIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
  BuildingOffice2Icon,
  ViewColumnsIcon,
  ChevronUpDownIcon,
  CheckIcon,
  ArrowLeftIcon,
} from '@heroicons/vue/24/outline'
import type { Project } from '@/types/project'

const route = useRoute()
const router = useRouter()
const projectStore = useProjectStore()

const projectId = computed(() => {
  const raw = route.params.id
  return raw ? String(raw) : ''
})

const currentProject = computed(() => {
  const idNum = Number(projectId.value)
  if (projectStore.currentProject?.id === idNum) {
    return projectStore.currentProject
  }
  return projectStore.projectList.find((p) => p.id === idNum) || projectStore.currentProject
})

const tabs = computed(() => {
  if (!projectId.value) return []
  const id = projectId.value
  return [
    { path: `/projects/${id}`,             label: '概览',     step: '',  icon: FolderIcon },
    ...(FEATURES.trendDashboard
      ? [{ path: `/projects/${id}/dashboard`, label: '趋势监测', step: '1', icon: ChartBarIcon }]
      : []),
    { path: `/projects/${id}/insights`,    label: '需求洞察', step: '2', icon: LightBulbIcon },
    { path: `/projects/${id}/personas`,    label: '用户画像', step: '3', icon: UserGroupIcon },
    { path: `/projects/${id}/competitors`, label: '竞品分析', step: '4', icon: BuildingOffice2Icon },
    { path: `/projects/${id}/board`,       label: '协作看板', step: '5', icon: ViewColumnsIcon },
  ]
})

function isActive(path: string): boolean {
  return route.path === path
}

function switchToProject(target: Project) {
  if (String(target.id) === projectId.value) return
  projectStore.switchProject(target)
  // 保持当前所在子模块，无缝切换项目
  const suffix = route.path.replace(/^\/projects\/[^/]+/, '')
  void router.push(`/projects/${target.id}${suffix}`)
}

onMounted(() => {
  if (!projectStore.projectList.length) {
    projectStore.fetchList({ size: 20 }).catch(() => {})
  }
})
</script>

<template>
  <div
    v-if="projectId"
    class="sticky top-14 z-10 bg-[color:var(--color-surface)]/95 backdrop-blur-md border-b border-[color:var(--color-border)]"
  >
    <div class="px-4 sm:px-6 lg:px-8">
      <div class="max-w-[1400px] mx-auto flex flex-col sm:flex-row sm:items-center justify-between gap-2 py-2 sm:py-0 sm:h-12">
        <!-- 左：返回项目列表 + 当前项目快速切换器 -->
        <div class="flex items-center gap-2 min-w-0 flex-shrink-0">
          <router-link
            to="/projects"
            class="inline-flex items-center justify-center w-7 h-7 rounded-md text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200 hover:bg-[color:var(--color-surface-muted)] transition-colors flex-shrink-0"
            title="返回全部项目"
          >
            <ArrowLeftIcon class="w-3.5 h-3.5" />
          </router-link>

          <Menu as="div" class="relative min-w-0">
            <MenuButton
              class="inline-flex items-center gap-1.5 max-w-[220px] px-2 py-1 rounded-md text-xs font-semibold text-neutral-800 dark:text-neutral-100 hover:bg-[color:var(--color-surface-muted)] transition-colors"
            >
              <span class="w-2 h-2 rounded-full bg-brand-500 flex-shrink-0" />
              <span class="truncate">{{ currentProject?.name || '当前项目' }}</span>
              <ChevronUpDownIcon
                v-if="projectStore.projectList.length > 1"
                class="w-3.5 h-3.5 text-neutral-400 flex-shrink-0"
              />
            </MenuButton>

            <transition
              enter-active-class="transition duration-150 ease-out"
              enter-from-class="transform scale-95 opacity-0"
              enter-to-class="transform scale-100 opacity-100"
              leave-active-class="transition duration-100 ease-in"
              leave-from-class="transform scale-100 opacity-100"
              leave-to-class="transform scale-95 opacity-0"
            >
              <MenuItems
                v-if="projectStore.projectList.length > 0"
                class="absolute left-0 mt-1.5 w-64 bg-[color:var(--color-surface-elevated)] rounded-xl shadow-overlay border border-[color:var(--color-border)] py-1.5 z-40 focus:outline-none max-h-72 overflow-y-auto"
              >
                <div class="px-3 py-1.5 text-[10px] font-medium uppercase tracking-wider text-neutral-400">
                  切换分析项目
                </div>
                <MenuItem
                  v-for="proj in projectStore.projectList"
                  :key="proj.id"
                  v-slot="{ active }"
                >
                  <button
                    type="button"
                    :class="[
                      'w-full flex items-center justify-between gap-2 px-3 py-2 text-left text-xs transition-colors',
                      active ? 'bg-[color:var(--color-surface-muted)]' : '',
                      String(proj.id) === projectId
                        ? 'text-brand-700 dark:text-brand-300 font-semibold'
                        : 'text-neutral-700 dark:text-neutral-300',
                    ]"
                    @click="switchToProject(proj)"
                  >
                    <div class="min-w-0 flex-1">
                      <p class="truncate">{{ proj.name }}</p>
                      <p class="text-[10px] text-neutral-400 truncate mt-0.5">{{ proj.industry }}</p>
                    </div>
                    <CheckIcon
                      v-if="String(proj.id) === projectId"
                      class="w-3.5 h-3.5 text-brand-600 dark:text-brand-400 flex-shrink-0"
                    />
                  </button>
                </MenuItem>
              </MenuItems>
            </transition>
          </Menu>
        </div>

        <!-- 右：工作流阶段 Tab 导航 -->
        <nav
          class="flex items-center gap-1 overflow-x-auto no-scrollbar -mx-1 px-1 sm:h-full"
          aria-label="项目模块导航"
        >
          <router-link
            v-for="tab in tabs"
            :key="tab.path"
            :to="tab.path"
            :class="[
              'relative inline-flex items-center gap-1.5 px-2.5 py-1.5 sm:h-full rounded-md sm:rounded-none text-xs font-medium whitespace-nowrap transition-colors',
              isActive(tab.path)
                ? 'text-brand-700 dark:text-brand-300 bg-brand-50/70 sm:bg-transparent dark:bg-brand-500/10 sm:dark:bg-transparent'
                : 'text-neutral-500 dark:text-neutral-400 hover:text-neutral-900 dark:hover:text-neutral-100',
            ]"
          >
            <component :is="tab.icon" class="w-3.5 h-3.5 flex-shrink-0" />
            <span>{{ tab.label }}</span>
            <span
              v-if="isActive(tab.path)"
              class="hidden sm:block absolute bottom-0 inset-x-1.5 h-0.5 rounded-full bg-brand-600 dark:bg-brand-400"
            />
          </router-link>
        </nav>
      </div>
    </div>
  </div>
</template>

<style scoped>
.no-scrollbar::-webkit-scrollbar {
  display: none;
}
.no-scrollbar {
  -ms-overflow-style: none;
  scrollbar-width: none;
}
</style>
