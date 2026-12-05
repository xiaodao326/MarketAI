import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useTeamStore } from '@/stores/team'
import { FEATURES } from '@/config/features'
import { toast } from '@/utils/feedback'
import type { UserInfo } from '@/types/auth'

const routes: RouteRecordRaw[] = [
  {
    path: '/',
    redirect: '/dashboard',
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/auth/LoginView.vue'),
    meta: { title: '登录', layout: 'auth', guest: true },
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('@/views/auth/RegisterView.vue'),
    meta: { title: '注册', layout: 'auth', guest: true },
  },
  {
    path: '/dashboard',
    name: 'dashboard',
    component: () => import('@/views/DashboardView.vue'),
    meta: { title: '工作台', requiresAuth: true, breadcrumb: ['工作台'] },
  },
  {
    path: '/projects',
    name: 'projects',
    component: () => import('@/views/ProjectsView.vue'),
    meta: { title: '项目列表', requiresAuth: true, breadcrumb: ['项目'] },
  },
  {
    path: '/projects/:id',
    name: 'project-detail',
    component: () => import('@/views/ProjectDetailView.vue'),
    meta: { title: '项目详情', requiresAuth: true, breadcrumb: ['项目', ':project'] },
  },
  {
    path: '/projects/:id/dashboard',
    name: 'project-dashboard',
    component: () => import('@/views/dashboard/DashboardView.vue'),
    meta: { title: '趋势仪表盘', requiresAuth: true, breadcrumb: ['项目', ':project', '趋势仪表盘'] },
  },
  {
    path: '/projects/:id/insights',
    name: 'project-insights',
    component: () => import('@/views/insights/InsightView.vue'),
    meta: { title: 'AI 需求洞察', requiresAuth: true, breadcrumb: ['项目', ':project', 'AI 需求洞察'] },
  },
  {
    path: '/projects/:id/personas',
    name: 'project-personas',
    component: () => import('@/views/personas/PersonaView.vue'),
    meta: { title: '用户画像', requiresAuth: true, breadcrumb: ['项目', ':project', '用户画像'] },
  },
  {
    path: '/projects/:id/competitors',
    name: 'project-competitors',
    component: () => import('@/views/competitors/CompetitorView.vue'),
    meta: { title: '竞品分析', requiresAuth: true, breadcrumb: ['项目', ':project', '竞品分析'] },
  },
  {
    path: '/projects/:id/board',
    name: 'project-board',
    component: () => import('@/views/board/BoardView.vue'),
    meta: { title: '项目看板', requiresAuth: true, breadcrumb: ['项目', ':project', '看板'] },
  },
  {
    path: '/reports',
    name: 'reports',
    component: () => import('@/views/reports/ReportListView.vue'),
    meta: { title: '报告', requiresAuth: true, breadcrumb: ['报告'] },
  },
  {
    path: '/reports/:id/edit',
    name: 'report-edit',
    component: () => import('@/views/reports/ReportEditView.vue'),
    meta: { title: '编辑报告', requiresAuth: true, breadcrumb: ['报告', '编辑'] },
  },
  {
    path: '/settings/datasources',
    name: 'datasource-settings',
    component: () => import('@/views/datasources/DataSourceView.vue'),
    meta: {
      title: '数据源管理',
      requiresAuth: true,
      requiresAdmin: true,
      breadcrumb: ['设置', '数据源管理'],
    },
  },
  {
    path: '/team/settings',
    name: 'team-settings',
    component: () => import('@/views/team/TeamSettingsView.vue'),
    meta: { title: '团队设置', requiresAuth: true, breadcrumb: ['团队设置'] },
  },
  {
    path: '/invitation/accept',
    name: 'invitation-accept',
    component: () => import('@/views/InvitationAcceptView.vue'),
    meta: { title: '接受邀请', layout: 'public' },
  },
  {
    path: '/share/:token',
    name: 'share',
    component: () => import('@/views/share/ShareView.vue'),
    meta: { title: '分享报告', layout: 'public' },
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/NotFoundView.vue'),
    meta: { title: '404' },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

// 路由守卫：认证与管理员权限检查
router.beforeEach(async (to, _from, next) => {
  document.title = `${to.meta.title || 'MarketAI'} · MarketAI`

  const userStore = useUserStore()

  if (to.meta.requiresAuth && !userStore.isLoggedIn) {
    next({ name: 'login', query: { redirect: to.fullPath } })
    return
  }

  // 受保护页面先确保团队上下文就绪，避免子组件先发资源请求拿到 8010
  if (to.meta.requiresAuth) {
    const teamStore = useTeamStore()
    try {
      await teamStore.ensureReady()
    } catch {
      toast.error('团队信息加载失败，请稍后重试')
      // 工作台自身失败时不再重定向，避免与请求拦截器形成刷新循环
      if (to.name !== 'dashboard') {
        next({ name: 'dashboard' })
        return
      }
    }
  }

  // 趋势仪表盘暂时下线：直接访问时回到项目概览
  if (to.name === 'project-dashboard' && !FEATURES.trendDashboard) {
    toast.info('趋势仪表盘暂时关闭，恢复后会在此通知')
    next({ name: 'project-detail', params: { id: to.params.id } })
    return
  }

  // 管理员页面：先确保用户信息已加载（刷新后 userInfo 可能缺少 isAdmin），再判断权限
  if (to.meta.requiresAdmin) {
    let info: UserInfo | null = null
    try {
      info = await userStore.ensureUserInfo()
    } catch {
      info = null
    }
    if (!info?.isAdmin) {
      toast.warning('仅管理员可访问数据源管理')
      next({ name: 'dashboard' })
      return
    }
  }

  if (to.meta.guest && userStore.isLoggedIn) {
    next({ name: 'dashboard' })
  } else {
    next()
  }
})

export default router
