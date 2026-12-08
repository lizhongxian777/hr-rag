import axios from 'axios'
import { ElMessage } from 'element-plus'

/**
 * Axios 实例。
 * - 自动注入 JWT；
 * - 统一解包后端 { code, message, data } 结构，业务代码只拿 data；
 * - 401 自动清理登录态并跳转登录页。
 */
const service = axios.create({
  baseURL: '/api',
  timeout: 120000
})

export const TOKEN_KEY = 'hr_rag_token'
export const USER_KEY = 'hr_rag_user'

service.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_KEY)
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

function redirectToLogin() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
  if (!window.location.hash.includes('/login')) {
    window.location.hash = '#/login'
  }
}

service.interceptors.response.use(
  (response) => {
    const body = response.data
    // 文件流等非标准响应直接透传
    if (!body || typeof body.code === 'undefined') {
      return body
    }
    if (body.code === 200) {
      return body.data
    }
    if (body.code === 401) {
      ElMessage.warning(body.message || '登录已过期')
      redirectToLogin()
      return Promise.reject(new Error(body.message))
    }
    ElMessage.error(body.message || '请求失败')
    return Promise.reject(new Error(body.message || '请求失败'))
  },
  (error) => {
    const status = error.response?.status
    if (status === 401) {
      ElMessage.warning('登录已过期，请重新登录')
      redirectToLogin()
    } else if (status === 403) {
      ElMessage.error('没有访问权限')
    } else if (status === 413) {
      ElMessage.error('上传文件过大')
    } else {
      ElMessage.error(error.response?.data?.message || error.message || '网络异常')
    }
    return Promise.reject(error)
  }
)

export default service
