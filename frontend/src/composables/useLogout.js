import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { logout as logoutApi } from '@/api'
import { useUserStore } from '@/stores/user'

/**
 * 统一的"安全退出"逻辑。
 *
 * <p>抽出为组合式函数的原因：账号菜单（UserMenu）、个人中心（Profile）都可能触发退出，
 * 若各写一遍，很容易出现"某处只清了 token 没清权限，导致菜单还残留"的不一致问题。</p>
 *
 * <p>退出步骤：二次确认 → 通知服务端 → 清 Pinia 与 localStorage → replace 到登录页。
 * `router.replace` 而非 `push`，是为了不留历史记录，避免用户点"后退"回到已登录界面。</p>
 */
export function useLogout() {
  const router = useRouter()
  const store = useUserStore()

  /**
   * @param {Object}  options
   * @param {boolean} options.confirm 是否需要二次确认（默认 true）
   * @param {string}  options.message  确认框文案
   * @returns {Promise<boolean>} 是否真正完成了退出
   */
  async function logout(options = {}) {
    const { confirm = true, message = '退出后需要重新登录才能继续咨询，确定退出吗？' } = options

    if (confirm) {
      try {
        await ElMessageBox.confirm(message, '退出登录', {
          confirmButtonText: '确定退出',
          cancelButtonText: '继续使用',
          type: 'warning'
        })
      } catch (e) {
        return false
      }
    }

    try {
      await logoutApi()
    } catch (e) {
      // 令牌可能已过期或网络不可用：不能因此让用户"退不出去"，继续本地清理
    }

    store.logout()
    try {
      sessionStorage.clear()
    } catch (e) {
      // 隐私模式下 sessionStorage 可能不可用，忽略
    }
    ElMessage.success('已安全退出')
    router.replace('/login')
    return true
  }

  return { logout }
}
