<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { RouterView, useRouter, useRoute } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useAppStore } from '@/stores/app'
import { useProjectStore } from '@/stores/project'
import {
  HomeIcon,
  FolderIcon,
  CircleStackIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
  BuildingOffice2Icon,
  ChevronLeftIcon,
  ChevronDoubleRightIcon,
  ArrowRightOnRectangleIcon,
  Bars3Icon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import { Menu, MenuButton, MenuItems, MenuItem } from '@headlessui/vue'
import Breadcrumb from '@/components/common/Breadcrumb.vue'
import ThemeToggle from '@/components/common/ThemeToggle.vue'
import ProjectSwitcher from '@/components/project/ProjectSwitcher.vue'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const appStore = useAppStore()
const projectStore = useProjectStore()

const mobileDrawerOpen = ref(false)

watch(
  () => route.fullPath,
  () => {
    mobileDrawerOpen.value = false
  },
)

interface NavItem {
  path: string
  label: string
  icon: typeof HomeIcon
  match?: (path: string) => boolean
}

const primaryNav: NavItem[] = [
  { path: '/dashboard',   label: '工作台',   icon: HomeIcon },
  { path: '/projects',    label: '项目',     icon: FolderIcon, match: (p) => p === '/projects' || /^\/projects\/?$/.test(p) },
  { path: '/datasources', label: '数据采集', icon: CircleStackIcon },
]

// 当前项目的子模块导航 — 仅在 /projects/:id/* 下显示
const projectNav = computed(() => {
  const id = route.params.id
  if (!id) return []
  return [
    { path: `/projects/${id}`,             label: '项目概览',   icon: FolderIcon },
    { path: `/projects/${id}/dashboard`,   label: '趋势仪表盘', icon: ChartBarIcon },
    { path: `/projects/${id}/insights`,    label: 'AI 需求洞察', icon: LightBulbIcon },
    { path: `/projects/${id}/personas`,    label: '用户画像',   icon: UserGroupIcon },
    { path: `/projects/${id}/competitors`, label: '竞品分析',   icon: BuildingOffice2Icon },
  ]
})

function isActive(item: NavItem) {
  if (item.match) return item.match(route.path)
  return route.path === item.path || route.path.startsWith(item.path + '/')
}

function isProjectNavActive(path: string) {
  return route.path === path
}

const userInitial = computed(() => {
  const name = userStore.userInfo?.nickname || userStore.userInfo?.email || 'U'
  return name.charAt(0).toUpperCase()
})

async function handleLogout() {
  await userStore.logout()
  router.push('/login')
}

function toggleSidebar() {
  appStore.toggleSidebar()
}
</script>

<template>
  <div class="min-h-screen flex bg-[color:var(--color-canvas)] text-[color:var(--color-text-primary)]">
    <!-- 移动端遮罩 -->
    <transition name="fade">
      <div
        v-if="mobileDrawerOpen"
        class="fixed inset-0 z-40 bg-slate-950/50 backdrop-blur-xs lg:hidden"
        @click="mobileDrawerOpen = false"
      />
    </transition>

    <!-- ====== 侧边栏 (桌面固定 + 移动端抽屉) ====== -->
    <aside
      :class="[
        'fixed inset-y-0 left-0 z-50 lg:z-30 flex flex-col bg-[color:var(--color-surface)] border-r border-[color:var(--color-border)]',
        'transition-all duration-200 ease-out',
        appStore.sidebarCollapsed ? 'lg:w-[68px]' : 'lg:w-[236px]',
        'w-[248px]',
        mobileDrawerOpen ? 'translate-x-0' : '-translate-x-full lg:translate-x-0',
      ]"
    >
      <!-- Logo -->
      <div class="h-16 flex items-center justify-between px-4 border-b border-[color:var(--color-border)]">
        <router-link to="/dashboard" class="flex items-center gap-2.5 min-w-0">
          <div class="w-8 h-8 rounded-lg bg-brand-gradient flex items-center justify-center flex-shrink-0 shadow-glow">
            <span class="text-white font-bold text-sm tracking-tight">M</span>
          </div>
          <div v-if="!appStore.sidebarCollapsed || mobileDrawerOpen" class="min-w-0">
            <div class="text-[15px] font-bold leading-tight tracking-tight text-neutral-900 dark:text-neutral-100">MarketAI</div>
            <div class="text-[10px] text-neutral-400 leading-tight mt-0.5">市场需求数据情报</div>
          </div>
        </router-link>
        <button
          type="button"
          class="lg:hidden p-1.5 rounded-md text-neutral-400 hover:text-neutral-600 dark:hover:text-neutral-200"
          @click="mobileDrawerOpen = false"
        >
          <XMarkIcon class="w-5 h-5" />
        </button>
      </div>

      <!-- 主导航 -->
      <nav class="flex-1 overflow-y-auto py-4 px-3 space-y-0.5">
        <div
          v-if="!appStore.sidebarCollapsed || mobileDrawerOpen"
          class="px-2.5 mb-1.5 text-[10px] uppercase tracking-wider text-neutral-400 font-semibold"
        >
          主导航
        </div>
        <router-link
          v-for="item in primaryNav"
          :key="item.path"
          :to="item.path"
          :class="[
            'group flex items-center gap-2.5 px-2.5 py-2 rounded-lg text-sm transition-all',
            isActive(item)
              ? 'bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 font-semibold'
              : 'text-neutral-600 dark:text-neutral-300 hover:bg-neutral-100 dark:hover:bg-neutral-800/70',
          ]"
        >
          <component :is="item.icon" class="w-[18px] h-[18px] flex-shrink-0" />
          <span v-if="!appStore.sidebarCollapsed || mobileDrawerOpen" class="truncate">{{ item.label }}</span>
        </router-link>

        <!-- 项目子导航(动态) -->
        <template v-if="projectNav.length">
          <div
            v-if="!appStore.sidebarCollapsed || mobileDrawerOpen"
            class="px-2.5 mt-6 mb-1.5 text-[10px] uppercase tracking-wider text-neutral-400 font-semibold"
          >
            当前项目
          </div>
          <div
            v-if="(!appStore.sidebarCollapsed || mobileDrawerOpen) && projectStore.currentProject"
            class="px-2.5 mb-2 text-xs text-brand-600 dark:text-brand-400 truncate font-semibold"
          >
            {{ projectStore.currentProject.name }}
          </div>
          <router-link
            v-for="item in projectNav"
            :key="item.path"
            :to="item.path"
            :class="[
              'group flex items-center gap-2.5 px-2.5 py-2 rounded-lg text-sm transition-all',
              isProjectNavActive(item.path)
                ? 'bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 font-semibold'
                : 'text-neutral-600 dark:text-neutral-300 hover:bg-neutral-100 dark:hover:bg-neutral-800/70',
            ]"
          >
            <component :is="item.icon" class="w-[18px] h-[18px] flex-shrink-0" />
            <span v-if="!appStore.sidebarCollapsed || mobileDrawerOpen" class="truncate">{{ item.label }}</span>
          </router-link>
        </template>
      </nav>

      <!-- 底部折叠 -->
      <div class="hidden lg:flex border-t border-[color:var(--color-border)] p-2 items-center">
        <button
          type="button"
          class="flex-1 inline-flex items-center justify-center gap-2 h-9 rounded-lg text-xs text-neutral-500 hover:text-neutral-800 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800/70 transition-colors"
          :title="appStore.sidebarCollapsed ? '展开侧栏' : '收起侧栏'"
          @click="toggleSidebar"
        >
          <ChevronDoubleRightIcon v-if="appStore.sidebarCollapsed" class="w-4 h-4" />
          <template v-else>
            <ChevronLeftIcon class="w-4 h-4" />
            <span>收起侧栏</span>
          </template>
        </button>
      </div>
    </aside>

    <!-- ====== 主内容区 ====== -->
    <div
      :class="[
        'flex-1 flex flex-col min-h-screen min-w-0 transition-[margin] duration-200 ease-out',
        appStore.sidebarCollapsed ? 'lg:ml-[68px]' : 'lg:ml-[236px]',
      ]"
    >
      <!-- 顶部 Header -->
      <header class="h-16 sticky top-0 z-20 bg-[color:var(--color-surface)]/90 backdrop-blur-md border-b border-[color:var(--color-border)] px-4 sm:px-6 flex items-center justify-between gap-3">
        <!-- 左: 移动菜单 + 面包屑 -->
        <div class="flex items-center gap-3 min-w-0 flex-1">
          <button
            type="button"
            class="lg:hidden p-1.5 rounded-md text-neutral-500 hover:bg-neutral-100 dark:hover:bg-neutral-800"
            aria-label="打开导航"
            @click="mobileDrawerOpen = true"
          >
            <Bars3Icon class="w-5 h-5" />
          </button>
          <Breadcrumb class="min-w-0" />
        </div>

        <!-- 右: 项目快切 + 主题 + 用户 -->
        <div class="flex items-center gap-2 flex-shrink-0">
          <ProjectSwitcher class="hidden md:block" />
          <ThemeToggle />

          <div class="w-px h-5 bg-[color:var(--color-border)] mx-1"></div>

          <!-- 用户菜单 -->
          <Menu as="div" class="relative">
            <MenuButton class="flex items-center gap-2 pl-1 pr-2 py-1 rounded-lg hover:bg-neutral-100 dark:hover:bg-neutral-800/70 transition-colors">
              <div class="w-7 h-7 rounded-lg bg-brand-gradient flex items-center justify-center text-white text-xs font-semibold">
                {{ userInitial }}
              </div>
              <span class="text-sm font-medium text-neutral-700 dark:text-neutral-200 hidden sm:block max-w-[110px] truncate">
                {{ userStore.userInfo?.nickname || '用户' }}
              </span>
            </MenuButton>
            <transition
              enter-active-class="transition duration-150 ease-out"
              enter-from-class="transform scale-95 opacity-0"
              enter-to-class="transform scale-100 opacity-100"
              leave-active-class="transition duration-100 ease-in"
              leave-from-class="transform scale-100 opacity-100"
              leave-to-class="transform scale-95 opacity-0"
            >
              <MenuItems class="absolute right-0 mt-2 w-56 bg-[color:var(--color-surface-elevated)] rounded-xl shadow-overlay border border-[color:var(--color-border)] p-1.5 focus:outline-none origin-top-right z-50">
                <div class="px-2.5 py-2 border-b border-[color:var(--color-border)] mb-1">
                  <p class="text-sm font-semibold text-neutral-900 dark:text-neutral-100 truncate">{{ userStore.userInfo?.nickname || '用户' }}</p>
                  <p class="text-xs text-neutral-500 truncate mt-0.5">{{ userStore.userInfo?.email }}</p>
                </div>
                <MenuItem v-slot="{ active }">
                  <button
                    type="button"
                    :class="['w-full flex items-center gap-2 px-2.5 py-2 text-xs font-medium rounded-lg transition-colors', active ? 'bg-neutral-100 dark:bg-neutral-800 text-neutral-900 dark:text-neutral-100' : 'text-neutral-700 dark:text-neutral-300']"
                    @click="router.push('/datasources')"
                  >
                    <CircleStackIcon class="w-4 h-4" />数据采集中心
                  </button>
                </MenuItem>
                <MenuItem v-slot="{ active }">
                  <button
                    type="button"
                    :class="['w-full flex items-center gap-2 px-2.5 py-2 text-xs font-medium rounded-lg transition-colors', active ? 'bg-neutral-100 dark:bg-neutral-800 text-neutral-900 dark:text-neutral-100' : 'text-neutral-700 dark:text-neutral-300']"
                    @click="router.push('/projects')"
                  >
                    <FolderIcon class="w-4 h-4" />项目管理
                  </button>
                </MenuItem>
                <div class="my-1 border-t border-[color:var(--color-border)]"></div>
                <MenuItem v-slot="{ active }">
                  <button
                    type="button"
                    :class="['w-full flex items-center gap-2 px-2.5 py-2 text-xs font-medium rounded-lg transition-colors', active ? 'bg-red-50 text-red-600 dark:bg-red-500/10 dark:text-red-400' : 'text-neutral-700 dark:text-neutral-300']"
                    @click="handleLogout"
                  >
                    <ArrowRightOnRectangleIcon class="w-4 h-4" />退出登录
                  </button>
                </MenuItem>
              </MenuItems>
            </transition>
          </Menu>
        </div>
      </header>

      <!-- 页面内容 -->
      <main class="flex-1 px-4 py-6 sm:px-6 lg:px-8 lg:py-7">
        <router-view v-slot="{ Component, route: r }">
          <transition name="page" mode="out-in">
            <component :is="Component" :key="r.fullPath" />
          </transition>
        </router-view>
      </main>
    </div>
  </div>
</template>
