<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { RouterView, useRouter, useRoute } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useAppStore } from '@/stores/app'
import { useProjectStore } from '@/stores/project'
import { useTeamStore } from '@/stores/team'
import { FEATURES } from '@/config/features'
import {
  HomeIcon,
  FolderIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
  BuildingOffice2Icon,
  ChevronLeftIcon,
  ChevronDoubleRightIcon,
  ArrowRightOnRectangleIcon,
  Bars3Icon,
  XMarkIcon,
  CircleStackIcon,
  DocumentTextIcon,
  ViewColumnsIcon,
  UsersIcon,
} from '@heroicons/vue/24/outline'
import { Menu, MenuButton, MenuItems, MenuItem } from '@headlessui/vue'
import Breadcrumb from '@/components/common/Breadcrumb.vue'
import ThemeToggle from '@/components/common/ThemeToggle.vue'
import TeamSwitcher from '@/components/team/TeamSwitcher.vue'
import ProjectSubNav from '@/components/project/ProjectSubNav.vue'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const appStore = useAppStore()
const projectStore = useProjectStore()
const teamStore = useTeamStore()

/** 移动端 / 中窄屏（< lg）侧边栏抽屉开关 */
const mobileMenuOpen = ref(false)

interface NavItem {
  path: string
  label: string
  icon: typeof HomeIcon
  match?: (path: string) => boolean
}

// 核心工作区导航：聚焦日常分析主线
const workspaceNav = computed<NavItem[]>(() => [
  { path: '/dashboard', label: '工作台', icon: HomeIcon },
  {
    path: '/projects',
    label: '分析项目',
    icon: FolderIcon,
    match: (p) => p === '/projects' || /^\/projects\/?$/.test(p),
  },
  { path: '/reports', label: '洞察报告', icon: DocumentTextIcon },
])

// 系统与管理导航：放在底部独立分组，不与业务主线混排
const systemNav = computed<NavItem[]>(() => [
  ...(userStore.isAdmin
    ? [{ path: '/settings/datasources', label: '数据源管理', icon: CircleStackIcon }]
    : []),
  { path: '/team/settings', label: '团队设置', icon: UsersIcon },
])

// 仅在已登录时初始化用户信息与团队上下文，避免登录页触发 403
onMounted(() => {
  if (!userStore.isLoggedIn) return
  userStore.ensureUserInfo().catch(() => {})
  teamStore.fetchTeams().catch(() => {})
})

// 路由切换时自动关闭移动端抽屉
watch(
  () => route.fullPath,
  () => {
    mobileMenuOpen.value = false
  },
)

const isInProject = computed(() => Boolean(route.params.id && route.path.startsWith('/projects/')))

// 当前项目的子模块导航 — 仅在 /projects/:id/* 下显示
const projectNav = computed(() => {
  const id = route.params.id
  if (!id || !route.path.startsWith('/projects/')) return []
  return [
    { path: `/projects/${id}`,             label: '项目概览',   icon: FolderIcon },
    ...(FEATURES.trendDashboard
      ? [{ path: `/projects/${id}/dashboard`, label: '趋势监测', icon: ChartBarIcon }]
      : []),
    { path: `/projects/${id}/insights`,    label: 'AI 需求洞察', icon: LightBulbIcon },
    { path: `/projects/${id}/personas`,    label: '用户画像',   icon: UserGroupIcon },
    { path: `/projects/${id}/competitors`, label: '竞品分析',   icon: BuildingOffice2Icon },
    { path: `/projects/${id}/board`,       label: '协作看板',   icon: ViewColumnsIcon },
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

function goTeamSettings() {
  void router.push('/team/settings')
}

function goDataSources() {
  void router.push('/settings/datasources')
}

function toggleSidebar() {
  appStore.toggleSidebar()
}
</script>

<template>
  <div class="min-h-screen flex bg-[color:var(--color-canvas)] text-[color:var(--color-text-primary)] overflow-x-clip">
    <!-- 移动端抽屉遮罩 -->
    <transition
      enter-active-class="transition-opacity duration-200 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition-opacity duration-150 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="mobileMenuOpen"
        class="fixed inset-0 z-40 bg-black/40 backdrop-blur-[1px] lg:hidden"
        @click="mobileMenuOpen = false"
      />
    </transition>

    <!-- ====== 侧边栏（桌面固定，小屏滑出抽屉） ====== -->
    <aside
      :class="[
        'fixed inset-y-0 left-0 z-50 lg:z-30 flex flex-col bg-[color:var(--color-surface-muted)] border-r border-[color:var(--color-border)]',
        'transition-[transform,width] duration-200 ease-out',
        mobileMenuOpen ? 'translate-x-0 w-[240px]' : '-translate-x-full lg:translate-x-0',
        appStore.sidebarCollapsed ? 'lg:w-[68px]' : 'lg:w-[240px]',
      ]"
    >
      <!-- Logo -->
      <div class="h-14 flex items-center justify-between px-4 border-b border-[color:var(--color-border)] flex-shrink-0">
        <router-link to="/dashboard" class="flex items-center gap-2.5 min-w-0">
          <div class="w-8 h-8 rounded-xl bg-brand-gradient flex items-center justify-center flex-shrink-0 shadow-glow">
            <span class="text-white font-bold text-sm tracking-tight">M</span>
          </div>
          <div :class="['min-w-0', appStore.sidebarCollapsed && 'lg:hidden']">
            <div class="text-[16px] font-bold leading-tight tracking-tight text-neutral-900 dark:text-white">
              MarketAI
            </div>
            <div class="text-[9px] uppercase tracking-[0.2em] text-brand-600/80 dark:text-brand-400/80 font-medium leading-tight mt-0.5">
              Intelligence
            </div>
          </div>
        </router-link>
        <button
          type="button"
          class="lg:hidden p-1.5 rounded-lg text-neutral-500 hover:bg-[color:var(--color-surface)] transition-colors"
          aria-label="关闭导航"
          @click="mobileMenuOpen = false"
        >
          <XMarkIcon class="w-5 h-5" />
        </button>
      </div>

      <!-- 导航区 -->
      <nav class="flex-1 overflow-y-auto py-4 px-3 space-y-5">
        <!-- 1. 工作区 -->
        <div>
          <div
            :class="[
              'px-2.5 mb-1.5 text-[10px] uppercase tracking-wider text-neutral-400 font-semibold',
              appStore.sidebarCollapsed && 'lg:hidden',
            ]"
          >
            工作区
          </div>
          <div class="space-y-0.5">
            <router-link
              v-for="item in workspaceNav"
              :key="item.path"
              :to="item.path"
              :title="appStore.sidebarCollapsed ? item.label : undefined"
              :class="[
                'group flex items-center gap-2.5 px-2.5 py-2 rounded-lg text-sm transition-all',
                isActive(item)
                  ? 'bg-brand-50/90 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 font-semibold ring-1 ring-inset ring-brand-500/15 dark:ring-brand-400/20'
                  : 'text-neutral-600 dark:text-neutral-400 hover:bg-[color:var(--color-surface-mid)] dark:hover:bg-white/[0.05] hover:text-neutral-900 dark:hover:text-neutral-100',
              ]"
            >
              <component :is="item.icon" class="w-[18px] h-[18px] flex-shrink-0" />
              <span :class="['truncate', appStore.sidebarCollapsed && 'lg:hidden']">{{ item.label }}</span>
            </router-link>
          </div>
        </div>

        <!-- 2. 当前项目分析流（进入具体项目时出现） -->
        <div v-if="projectNav.length">
          <div
            :class="[
              'px-2.5 mb-1 text-[10px] uppercase tracking-wider text-neutral-400 font-semibold',
              appStore.sidebarCollapsed && 'lg:hidden',
            ]"
          >
            当前项目
          </div>
          <div
            v-if="projectStore.currentProject"
            :class="[
              'px-2.5 mb-2 text-xs text-brand-600 dark:text-brand-400 truncate font-medium',
              appStore.sidebarCollapsed && 'lg:hidden',
            ]"
            :title="projectStore.currentProject.name"
          >
            {{ projectStore.currentProject.name }}
          </div>
          <div class="space-y-0.5">
            <router-link
              v-for="item in projectNav"
              :key="item.path"
              :to="item.path"
              :title="appStore.sidebarCollapsed ? item.label : undefined"
              :class="[
                'group flex items-center gap-2.5 px-2.5 py-2 rounded-lg text-sm transition-all',
                isProjectNavActive(item.path)
                  ? 'bg-brand-50/90 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 font-semibold ring-1 ring-inset ring-brand-500/15 dark:ring-brand-400/20'
                  : 'text-neutral-600 dark:text-neutral-400 hover:bg-[color:var(--color-surface-mid)] dark:hover:bg-white/[0.05] hover:text-neutral-900 dark:hover:text-neutral-100',
              ]"
            >
              <component :is="item.icon" class="w-[18px] h-[18px] flex-shrink-0" />
              <span :class="['truncate', appStore.sidebarCollapsed && 'lg:hidden']">{{ item.label }}</span>
            </router-link>
          </div>
        </div>

        <!-- 3. 管理与设置 -->
        <div>
          <div
            :class="[
              'px-2.5 mb-1.5 text-[10px] uppercase tracking-wider text-neutral-400 font-semibold',
              appStore.sidebarCollapsed && 'lg:hidden',
            ]"
          >
            管理与设置
          </div>
          <div class="space-y-0.5">
            <router-link
              v-for="item in systemNav"
              :key="item.path"
              :to="item.path"
              :title="appStore.sidebarCollapsed ? item.label : undefined"
              :class="[
                'group flex items-center gap-2.5 px-2.5 py-2 rounded-lg text-sm transition-all',
                isActive(item)
                  ? 'bg-brand-50/90 dark:bg-brand-500/15 text-brand-700 dark:text-brand-300 font-semibold ring-1 ring-inset ring-brand-500/15 dark:ring-brand-400/20'
                  : 'text-neutral-600 dark:text-neutral-400 hover:bg-[color:var(--color-surface-mid)] dark:hover:bg-white/[0.05] hover:text-neutral-900 dark:hover:text-neutral-100',
              ]"
            >
              <component :is="item.icon" class="w-[18px] h-[18px] flex-shrink-0" />
              <span :class="['truncate', appStore.sidebarCollapsed && 'lg:hidden']">{{ item.label }}</span>
            </router-link>
          </div>
        </div>
      </nav>

      <!-- 底部: 桌面端折叠按钮 -->
      <div class="hidden lg:flex border-t border-[color:var(--color-border)] p-2 items-center">
        <button
          type="button"
          class="flex-1 inline-flex items-center justify-center gap-2 h-9 rounded-lg text-xs text-neutral-400 hover:text-neutral-700 dark:hover:text-neutral-200 hover:bg-[color:var(--color-surface)] dark:hover:bg-neutral-800 transition-colors"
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
        appStore.sidebarCollapsed ? 'lg:ml-[68px]' : 'lg:ml-[240px]',
      ]"
    >
      <!-- 顶部 Header -->
      <header class="h-14 sticky top-0 z-20 bg-[color:var(--color-canvas)]/90 backdrop-blur-md border-b border-[color:var(--color-border)] px-4 sm:px-6 flex items-center justify-between gap-3">
        <!-- 左: 移动菜单触发器 + 面包屑 -->
        <div class="flex items-center gap-2.5 min-w-0 flex-1">
          <button
            type="button"
            class="lg:hidden p-1.5 -ml-1 rounded-lg text-neutral-500 hover:bg-[color:var(--color-surface-muted)] dark:hover:bg-neutral-800 transition-colors"
            aria-label="打开导航"
            @click="mobileMenuOpen = true"
          >
            <Bars3Icon class="w-5 h-5" />
          </button>
          <Breadcrumb class="min-w-0" />
        </div>

        <!-- 右: 工具栏（仅保留有真实功能的控件） -->
        <div class="flex items-center gap-1.5 flex-shrink-0">
          <ThemeToggle />

          <div class="w-px h-5 bg-[color:var(--color-border)] mx-1 hidden sm:block" />

          <!-- 团队切换 -->
          <TeamSwitcher />

          <div class="w-px h-5 bg-[color:var(--color-border)] mx-1" />

          <!-- 用户菜单 -->
          <Menu as="div" class="relative">
            <MenuButton class="flex items-center gap-2 pl-1 pr-2 py-1 rounded-lg hover:bg-[color:var(--color-surface-muted)] dark:hover:bg-neutral-800 transition-colors">
              <div class="w-7 h-7 rounded-lg bg-brand-gradient flex items-center justify-center text-white text-xs font-semibold shadow-sm">
                {{ userInitial }}
              </div>
              <span class="text-sm text-neutral-700 dark:text-neutral-200 hidden sm:block max-w-[100px] truncate">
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
              <MenuItems class="absolute right-0 mt-2 w-56 bg-[color:var(--color-surface-elevated)] rounded-xl shadow-overlay border border-[color:var(--color-border)] py-1.5 px-1.5 focus:outline-none origin-top-right z-50">
                <div class="px-2.5 py-2 border-b border-[color:var(--color-border)] mb-1">
                  <p class="text-sm font-medium text-neutral-900 dark:text-neutral-100 truncate">
                    {{ userStore.userInfo?.nickname || '用户' }}
                  </p>
                  <p class="text-xs text-neutral-500 truncate mt-0.5">
                    {{ userStore.userInfo?.email }}
                  </p>
                </div>
                <MenuItem v-slot="{ active }">
                  <button
                    type="button"
                    :class="[
                      'w-full flex items-center gap-2 px-2.5 py-2 text-sm rounded-lg transition-colors',
                      active
                        ? 'bg-[color:var(--color-surface-muted)] dark:bg-neutral-800 text-neutral-900 dark:text-neutral-100'
                        : 'text-neutral-700 dark:text-neutral-300',
                    ]"
                    @click="goTeamSettings"
                  >
                    <UsersIcon class="w-4 h-4" />团队设置
                  </button>
                </MenuItem>
                <MenuItem v-if="userStore.isAdmin" v-slot="{ active }">
                  <button
                    type="button"
                    :class="[
                      'w-full flex items-center gap-2 px-2.5 py-2 text-sm rounded-lg transition-colors',
                      active
                        ? 'bg-[color:var(--color-surface-muted)] dark:bg-neutral-800 text-neutral-900 dark:text-neutral-100'
                        : 'text-neutral-700 dark:text-neutral-300',
                    ]"
                    @click="goDataSources"
                  >
                    <CircleStackIcon class="w-4 h-4" />数据源管理
                  </button>
                </MenuItem>
                <div class="my-1 border-t border-[color:var(--color-border)]" />
                <MenuItem v-slot="{ active }">
                  <button
                    type="button"
                    :class="[
                      'w-full flex items-center gap-2 px-2.5 py-2 text-sm rounded-lg transition-colors',
                      active
                        ? 'bg-red-50 text-red-600 dark:bg-red-500/10 dark:text-red-400'
                        : 'text-neutral-700 dark:text-neutral-300',
                    ]"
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

      <!-- 项目模块快捷子导航栏（仅项目详情及子页显示） -->
      <ProjectSubNav v-if="isInProject" />

      <!-- 页面内容 -->
      <main class="flex-1 px-4 py-5 sm:px-6 sm:py-6 lg:px-8 lg:py-7 min-w-0">
        <router-view v-slot="{ Component, route: r }">
          <transition name="page" mode="out-in">
            <component :is="Component" :key="r.fullPath" />
          </transition>
        </router-view>
      </main>
    </div>
  </div>
</template>
