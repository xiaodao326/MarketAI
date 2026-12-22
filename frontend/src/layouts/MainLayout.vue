<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { RouterView, useRouter, useRoute } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useTeamStore } from '@/stores/team'
import { usePermission } from '@/composables/usePermission'
import {
  ArrowRightOnRectangleIcon,
  Bars3Icon,
  XMarkIcon,
  CircleStackIcon,
  UsersIcon,
  PlusIcon,
} from '@heroicons/vue/24/outline'
import { Menu, MenuButton, MenuItems, MenuItem } from '@headlessui/vue'
import ThemeToggle from '@/components/common/ThemeToggle.vue'
import TeamSwitcher from '@/components/team/TeamSwitcher.vue'
import ProjectSubNav from '@/components/project/ProjectSubNav.vue'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const teamStore = useTeamStore()
const { canEditContent } = usePermission()

const mobileMenuOpen = ref(false)

interface NavItem {
  path: string
  label: string
  match?: (path: string) => boolean
}

const topNav = computed<NavItem[]>(() => [
  { path: '/dashboard', label: '工作台' },
  {
    path: '/projects',
    label: '分析项目',
    match: (p) => p === '/projects' || p.startsWith('/projects/'),
  },
  { path: '/reports', label: '洞察报告' },
  ...(userStore.isAdmin
    ? [{ path: '/settings/datasources', label: '数据源' }]
    : []),
  { path: '/team/settings', label: '团队' },
])

onMounted(() => {
  if (!userStore.isLoggedIn) return
  userStore.ensureUserInfo().catch(() => {})
  teamStore.fetchTeams().catch(() => {})
})

watch(
  () => route.fullPath,
  () => {
    mobileMenuOpen.value = false
  },
)

const isInProject = computed(() => Boolean(route.params.id && route.path.startsWith('/projects/')))

/** 首页、项目列表、项目概览自带全宽通栏 Hero，无需外层多余留白 */
const isFullBleedPage = computed(() => {
  return (
    route.name === 'dashboard'
    || route.name === 'projects'
    || route.name === 'project-detail'
  )
})

function isActive(item: NavItem) {
  if (item.match) return item.match(route.path)
  return route.path === item.path || route.path.startsWith(item.path + '/')
}

const userInitial = computed(() => {
  const name = userStore.userInfo?.nickname || userStore.userInfo?.email || 'U'
  return name.charAt(0).toUpperCase()
})

async function handleLogout() {
  await userStore.logout()
  router.push('/login')
}

function goCreateProject() {
  void router.push({ path: '/projects', query: { create: '1' } })
}
</script>

<template>
  <div class="min-h-screen flex flex-col bg-[color:var(--color-canvas)] text-[color:var(--color-text-primary)] overflow-x-clip">
    <!-- ====== 顶部通栏主导航（Cloudflare 官网式全宽顶栏，彻底释放横向空间） ====== -->
    <header class="sticky top-0 z-30 h-16 bg-[color:var(--color-surface)]/95 backdrop-blur-md border-b border-[color:var(--color-border)]">
      <div class="max-w-[1360px] mx-auto h-full px-4 sm:px-6 lg:px-8 flex items-center justify-between gap-4">
        <!-- 左：几何品牌标识 + 水平主导航 -->
        <div class="flex items-center gap-7 min-w-0">
          <router-link to="/dashboard" class="flex items-center gap-2.5 flex-shrink-0 group">
            <!-- Cloudflare 灵感云脉冲几何徽标 -->
            <div class="w-8 h-8 rounded-md bg-brand-500 flex items-center justify-center transition-transform duration-150 group-hover:scale-105">
              <svg class="w-5 h-5 text-white" viewBox="0 0 24 24" fill="none">
                <path
                  d="M4 15.5L8.5 11L12 14.5L17.5 8.5L20 11"
                  stroke="currentColor"
                  stroke-width="2.2"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
                <circle cx="17.5" cy="8.5" r="2" fill="currentColor" />
              </svg>
            </div>
            <div class="flex items-baseline gap-1.5">
              <span class="text-[17px] font-bold tracking-[-0.02em] text-neutral-900 dark:text-white">
                MarketAI
              </span>
              <span class="hidden xl:inline-block text-[10px] font-mono uppercase tracking-[0.14em] text-brand-600 dark:text-brand-400 font-semibold">
                Cloud
              </span>
            </div>
          </router-link>

          <div class="hidden lg:block w-px h-5 bg-[color:var(--color-border)]" />

          <!-- 主导航水平条（lg+ 展示，避免 768px 窄屏与右侧工具栏重叠） -->
          <nav class="hidden lg:flex items-center gap-1 h-16" aria-label="主导航">
            <router-link
              v-for="item in topNav"
              :key="item.path"
              :to="item.path"
              :class="[
                'relative inline-flex items-center h-full px-3 text-[13.5px] font-medium transition-colors whitespace-nowrap',
                isActive(item)
                  ? 'text-neutral-900 dark:text-white font-semibold'
                  : 'text-neutral-500 dark:text-neutral-400 hover:text-neutral-900 dark:hover:text-white',
              ]"
            >
              <span>{{ item.label }}</span>
              <span
                v-if="isActive(item)"
                class="absolute bottom-0 inset-x-2 h-[2.5px] bg-brand-500 rounded-t-sm"
              />
            </router-link>
          </nav>
        </div>

        <!-- 右：全局新建按钮 + 主题 + 团队 + 用户 -->
        <div class="flex items-center gap-2 flex-shrink-0">
          <button
            v-if="canEditContent"
            type="button"
            class="hidden sm:inline-flex items-center gap-1.5 h-8 px-3 rounded-md bg-brand-500 hover:bg-brand-600 text-white text-xs font-semibold transition-colors"
            @click="goCreateProject"
          >
            <PlusIcon class="w-3.5 h-3.5 stroke-[2.5]" />
            <span>新建项目</span>
          </button>

          <div class="hidden sm:block w-px h-5 bg-[color:var(--color-border)] mx-0.5" />

          <ThemeToggle />

          <TeamSwitcher />

          <!-- 用户菜单 -->
          <Menu as="div" class="relative">
            <MenuButton class="flex items-center gap-2 pl-1 pr-2 py-1 rounded-md hover:bg-[color:var(--color-surface-muted)] transition-colors">
              <div class="w-7 h-7 rounded-md bg-neutral-900 dark:bg-brand-500 flex items-center justify-center text-white text-xs font-semibold">
                {{ userInitial }}
              </div>
              <span class="text-xs font-medium text-neutral-700 dark:text-neutral-200 hidden lg:block max-w-[90px] truncate">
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
              <MenuItems class="absolute right-0 mt-2 w-56 bg-[color:var(--color-surface-elevated)] rounded-lg shadow-overlay border border-[color:var(--color-border)] py-1.5 px-1.5 focus:outline-none origin-top-right z-50">
                <div class="px-2.5 py-2 border-b border-[color:var(--color-border)] mb-1">
                  <p class="text-sm font-semibold text-neutral-900 dark:text-white truncate">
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
                      'w-full flex items-center gap-2 px-2.5 py-2 text-xs font-medium rounded-md transition-colors',
                      active
                        ? 'bg-[color:var(--color-surface-muted)] text-neutral-900 dark:text-white'
                        : 'text-neutral-700 dark:text-neutral-300',
                    ]"
                    @click="router.push('/team/settings')"
                  >
                    <UsersIcon class="w-4 h-4" />团队设置
                  </button>
                </MenuItem>
                <MenuItem v-if="userStore.isAdmin" v-slot="{ active }">
                  <button
                    type="button"
                    :class="[
                      'w-full flex items-center gap-2 px-2.5 py-2 text-xs font-medium rounded-md transition-colors',
                      active
                        ? 'bg-[color:var(--color-surface-muted)] text-neutral-900 dark:text-white'
                        : 'text-neutral-700 dark:text-neutral-300',
                    ]"
                    @click="router.push('/settings/datasources')"
                  >
                    <CircleStackIcon class="w-4 h-4" />数据源管理
                  </button>
                </MenuItem>
                <div class="my-1 border-t border-[color:var(--color-border)]" />
                <MenuItem v-slot="{ active }">
                  <button
                    type="button"
                    :class="[
                      'w-full flex items-center gap-2 px-2.5 py-2 text-xs font-medium rounded-md transition-colors',
                      active
                        ? 'bg-red-50 text-red-600 dark:bg-red-500/15 dark:text-red-400'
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

          <!-- 移动端 / 窄屏导航展开按钮 -->
          <button
            type="button"
            class="lg:hidden p-2 rounded-md text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)] transition-colors"
            aria-label="打开导航"
            @click="mobileMenuOpen = !mobileMenuOpen"
          >
            <XMarkIcon v-if="mobileMenuOpen" class="w-5 h-5" />
            <Bars3Icon v-else class="w-5 h-5" />
          </button>
        </div>
      </div>

      <!-- 移动端下拉导航栏 -->
      <transition
        enter-active-class="transition duration-150 ease-out"
        enter-from-class="opacity-0 -translate-y-2"
        enter-to-class="opacity-100 translate-y-0"
        leave-active-class="transition duration-100 ease-in"
        leave-from-class="opacity-100 translate-y-0"
        leave-to-class="opacity-0 -translate-y-2"
      >
        <div
          v-if="mobileMenuOpen"
          class="lg:hidden bg-white dark:bg-[#141414] border-b border-[color:var(--color-border)] px-4 py-3 space-y-1 shadow-overlay"
        >
          <router-link
            v-for="item in topNav"
            :key="item.path"
            :to="item.path"
            :class="[
              'block px-3 py-2 rounded-md text-sm font-medium transition-colors',
              isActive(item)
                ? 'bg-brand-50 dark:bg-brand-500/15 text-brand-700 dark:text-brand-400 font-semibold'
                : 'text-neutral-600 dark:text-neutral-300 hover:bg-[color:var(--color-surface-muted)]',
            ]"
          >
            {{ item.label }}
          </router-link>
          <button
            v-if="canEditContent"
            type="button"
            class="w-full mt-2 flex items-center justify-center gap-1.5 h-9 rounded-md bg-brand-500 text-white text-sm font-semibold"
            @click="goCreateProject"
          >
            <PlusIcon class="w-4 h-4" />新建项目
          </button>
        </div>
      </transition>
    </header>

    <!-- 项目上下文吸顶工作流导航条（仅项目详情与分析子页显示） -->
    <ProjectSubNav v-if="isInProject" />

    <!-- ====== 主内容区 ====== -->
    <main :class="['flex-1 w-full min-w-0', !isFullBleedPage && 'px-4 py-6 sm:px-6 lg:px-8 lg:py-8']">
      <router-view v-slot="{ Component, route: r }">
        <transition name="page" mode="out-in">
          <component :is="Component" :key="r.fullPath" />
        </transition>
      </router-view>
    </main>
  </div>
</template>
