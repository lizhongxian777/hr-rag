import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { getMe, getPermissions, login as loginApi } from '@/api'
import { TOKEN_KEY, USER_KEY } from '@/utils/request'

/**
 * 用户状态：Token、用户信息、权限编码。
 * 持久化到 localStorage，刷新页面后自动恢复。
 */
export const useUserStore = defineStore('user', () => {
  const token = ref(localStorage.getItem(TOKEN_KEY) || '')
  const user = ref(JSON.parse(localStorage.getItem(USER_KEY) || 'null'))
  const permissions = ref([])

  const isLogin = computed(() => !!token.value)
  const roles = computed(() => user.value?.roles || [])
  const isAdmin = computed(() => roles.value.some((r) => r === 'KB_ADMIN' || r === 'SUPER_ADMIN'))
  const isSuperAdmin = computed(() => roles.value.includes('SUPER_ADMIN'))
  // V2.8：商家账号与业主账号，用于路由隔离（参考 isAdmin 的角色来源写法）
  const isMerchant = computed(() => roles.value.some((r) => r === 'MERCHANT'))
  const isOwner = computed(() => roles.value.some((r) => r === 'OWNER'))
  const displayName = computed(() => user.value?.realName || user.value?.username || '未登录')

  /** 是否有某个权限（按钮级控制） */
  const hasPerm = (code) => permissions.value.includes(code)

  async function login(form) {
    const data = await loginApi(form)
    token.value = data.token
    user.value = data.user
    localStorage.setItem(TOKEN_KEY, data.token)
    localStorage.setItem(USER_KEY, JSON.stringify(data.user))
    await loadPermissions()
    return data
  }

  async function loadPermissions() {
    try {
      permissions.value = await getPermissions()
    } catch (e) {
      permissions.value = []
    }
  }

  async function refresh() {
    if (!token.value) return
    user.value = await getMe()
    localStorage.setItem(USER_KEY, JSON.stringify(user.value))
    await loadPermissions()
  }

  function logout() {
    token.value = ''
    user.value = null
    permissions.value = []
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  }

  return {
    token, user, permissions, isLogin, roles, isAdmin, isSuperAdmin, isMerchant, isOwner, displayName,
    hasPerm, login, loadPermissions, refresh, logout
  }
})
