/**
 * 前端功能开关。
 *
 * 趋势仪表盘当前因数据来源仍在接入中而下线：隐藏导航、项目功能卡、
 * 登录页特性列表，并拦截直接访问 /projects/:id/dashboard。
 * 恢复时只需把 trendDashboard 改为 true。
 */
export const FEATURES: { trendDashboard: boolean } = {
  trendDashboard: false,
}
