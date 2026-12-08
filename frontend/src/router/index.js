import { createRouter, createWebHashHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'

/**
 * 路由表。
 * - /login：登录页；
 * - /：业主问答页（需登录）；
 * - /admin/**：管理后台（需 KB_ADMIN 或 SUPER_ADMIN）；
 * - /merchant/**：V2.8 商家工作台（需 MERCHANT）。
 */
const routes = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/Login.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/',
    name: 'chat',
    component: () => import('@/views/Chat.vue'),
    meta: { title: '智能问答' }
  },
  {
    // 个人中心：业主与管理员都可访问（管理员从后台也能进来）
    path: '/profile',
    name: 'profile',
    component: () => import('@/views/Profile.vue'),
    meta: { title: '个人中心' }
  },
  {
    // 问答大厅：策展广场，全部登录用户可见
    path: '/hall',
    name: 'hall',
    component: () => import('@/views/Hall.vue'),
    meta: { title: '问答大厅' }
  },
  {
    // 我的收藏
    path: '/favorites',
    name: 'favorites',
    component: () => import('@/views/Favorite.vue'),
    meta: { title: '我的收藏' }
  },
  {
    // V2.5：我的房屋（登记房屋参数，问答个性化建议）
    path: '/house',
    name: 'house',
    component: () => import('@/views/MyHouse.vue'),
    meta: { title: '我的房屋' }
  },
  {
    // V2.7：内置技能广场（结构化报告、参数追问、导出与历史回看）
    path: '/skills',
    name: 'skills',
    component: () => import('@/views/SkillHub.vue'),
    meta: { title: '技能广场' }
  },
  {
    // V2.8 + V2.9：双区域商城（平台商品区 / 入驻商家商品区）
    path: '/mall',
    name: 'mall',
    component: () => import('@/views/Mall.vue'),
    meta: { title: '商城推荐' }
  },
  {
    // V2.9：统一的站内商品详情终点（商家商品未配置外部 URL 时承接）
    path: '/mall/product/:id',
    name: 'productDetail',
    component: () => import('@/views/ProductDetail.vue'),
    meta: { title: '商品详情' }
  },
  {
    // V2.9：业主与入驻商家一对一私聊
    path: '/messages',
    name: 'messages',
    component: () => import('@/views/Messages.vue'),
    meta: { title: '我的私信' }
  },
  {
    path: '/admin',
    component: () => import('@/views/admin/AdminLayout.vue'),
    meta: { admin: true },
    children: [
      { path: '', redirect: '/admin/dashboard' },
      { path: 'dashboard', name: 'dashboard', component: () => import('@/views/admin/Dashboard.vue'), meta: { title: '运营看板', admin: true } },
      { path: 'documents', name: 'documents', component: () => import('@/views/admin/Documents.vue'), meta: { title: '知识库管理', admin: true } },
      { path: 'crawler', name: 'crawler', component: () => import('@/views/admin/Crawler.vue'), meta: { title: '爬虫采集', admin: true } },
      { path: 'review', name: 'review', component: () => import('@/views/admin/Review.vue'), meta: { title: '采集审核', admin: true } },
      { path: 'hall', name: 'hallReview', component: () => import('@/views/admin/HallReview.vue'), meta: { title: '大厅审核', admin: true } },
      { path: 'users', name: 'users', component: () => import('@/views/admin/Users.vue'), meta: { title: '用户管理', admin: true } },
      { path: 'sessions', name: 'sessions', component: () => import('@/views/admin/Sessions.vue'), meta: { title: '会话记录', admin: true } },
      { path: 'changelog', name: 'changelog', component: () => import('@/views/admin/ChangeLog.vue'), meta: { title: '系统日志', admin: true } },
      // V2.8：商家与商品审核
      { path: 'merchant-audit', name: 'merchantAudit', component: () => import('@/views/admin/MerchantAudit.vue'), meta: { title: '商家入驻审核', admin: true } },
      { path: 'product-audit', name: 'productAudit', component: () => import('@/views/admin/ProductAudit.vue'), meta: { title: '商品审核', admin: true } }
    ]
  },
  {
    // V2.8：商家工作台（独立布局，仅 MERCHANT 可进入）
    path: '/merchant',
    component: () => import('@/layouts/MerchantLayout.vue'),
    meta: { merchant: true },
    children: [
      { path: '', name: 'merchantHome', component: () => import('@/views/merchant/MerchantHome.vue'), meta: { title: '工作台概览', merchant: true } },
      { path: 'products', name: 'merchantProducts', component: () => import('@/views/merchant/MerchantProducts.vue'), meta: { title: '商品管理', merchant: true } },
      { path: 'messages', name: 'merchantMessages', component: () => import('@/views/merchant/MerchantMessages.vue'), meta: { title: '业主咨询', merchant: true } },
      { path: 'dashboard', name: 'merchantDashboard', component: () => import('@/views/merchant/MerchantDashboard.vue'), meta: { title: '需求趋势看板', merchant: true } }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

/** 业主端页面：商家账号一律不得进入（回到商家工作台） */
const OWNER_PAGES = ['/chat', '/mall', '/skills', '/house', '/favorites', '/hall', '/profile', '/messages']
function isOwnerPage(path) {
  if (path === '/') return true
  return OWNER_PAGES.some((p) => path === p || path.startsWith(p + '/'))
}

const router = createRouter({
  history: createWebHashHistory(),
  routes
})

router.beforeEach((to) => {
  const store = useUserStore()
  document.title = to.meta.title ? `${to.meta.title} | 家装规范智能助手` : '家装规范智能助手'

  if (to.meta.public) {
    return true
  }
  if (!store.isLogin) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // V2.8：商家账号只允许停留在商家工作台，访问管理端 / 业主端一律送回 /merchant
  if (store.isMerchant && (to.meta.admin || to.path.startsWith('/admin') || isOwnerPage(to.path))) {
    ElMessage.warning('商家账号请使用商家工作台')
    return { path: '/merchant' }
  }
  // V2.8：商家工作台要求已登录且具备 MERCHANT 角色，否则回到业主首页
  if (to.meta.merchant === true && !store.isMerchant) {
    ElMessage.warning('仅商家账号可访问商家工作台')
    return { path: '/' }
  }
  if (to.meta.admin && !store.isAdmin) {
    return { path: '/' }
  }
  return true
})

export default router
