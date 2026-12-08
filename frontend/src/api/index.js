import request from '@/utils/request'

/**
 * 接口统一出口。
 * 与后端 Controller 一一对应，便于论文"接口文档"章节逐条对照。
 */

/* ---------------- 认证 ---------------- */
export const login = (data) => request.post('/auth/login', data)
export const getMe = () => request.get('/auth/me')
export const getPermissions = () => request.get('/auth/permissions')
export const changePassword = (data) => request.put('/auth/password', data)
export const logout = () => request.post('/auth/logout')

/* ---------------- V2.6 账号自助（注册 / 改绑 / 邮箱找回密码） ---------------- */
export const register = (data) => request.post('/auth/register', data)
export const sendCode = (data) => request.post('/auth/code/send', data)
export const sendBindEmailCode = (email) => request.post('/auth/profile/email/code', { email })
export const updateMyProfile = (data) => request.put('/auth/profile', data)
export const forgotSend = (data) => request.post('/auth/password/forgot/send', data)
export const forgotVerify = (data) => request.post('/auth/password/forgot/verify', data)
export const forgotReset = (data) => request.post('/auth/password/forgot/reset', data)

/* ---------------- 用户管理 ---------------- */
export const pageUsers = (params) => request.get('/users', { params })
export const createUser = (data) => request.post('/users', data)
export const updateUser = (id, data) => request.put(`/users/${id}`, data)
export const deleteUser = (id) => request.delete(`/users/${id}`)
export const resetPassword = (id, data) => request.put(`/users/${id}/password`, data)
export const updateUserStatus = (id, data) => request.put(`/users/${id}/status`, data)
export const assignRoles = (id, data) => request.put(`/users/${id}/roles`, data)
export const listRoles = () => request.get('/users/roles')

/* ---------------- 知识库文档 ---------------- */
export const pageDocuments = (params) => request.get('/documents', { params })
export const getDocument = (id) => request.get(`/documents/${id}`)
export const getChunks = (id) => request.get(`/documents/${id}/chunks`)
export const uploadDocument = (formData) =>
  request.post('/documents/upload', formData, { headers: { 'Content-Type': 'multipart/form-data' } })
export const updateDocument = (id, data) => request.put(`/documents/${id}`, data)
export const reviewDocument = (id, data) => request.post(`/documents/${id}/review`, data)
export const reparseDocument = (id) => request.post(`/documents/${id}/reparse`)
export const indexDocument = (id) => request.post(`/documents/${id}/index`)
export const discardDocument = (id) => request.post(`/documents/${id}/discard`)
export const deleteDocument = (id) => request.delete(`/documents/${id}`)
export const updateChunk = (chunkId, data) => request.put(`/documents/chunks/${chunkId}`, data)
export const updateChunkEnabled = (chunkId, enabled) =>
  request.put(`/documents/chunks/${chunkId}/enabled`, null, { params: { enabled } })
export const deleteChunk = (chunkId) => request.delete(`/documents/chunks/${chunkId}`)
export const vectorStatus = () => request.get('/documents/vector/status')
export const rebuildVectors = () => request.post('/documents/vector/rebuild')
export const verifyDocument = (id) => request.get(`/documents/${id}/verify`)

/* ---------------- 爬虫 ---------------- */
export const pageTasks = (params) => request.get('/crawler/tasks', { params })
export const createTask = (data) => request.post('/crawler/tasks', data)
export const startTask = (id) => request.post(`/crawler/tasks/${id}/start`)
export const stopTask = (id) => request.post(`/crawler/tasks/${id}/stop`)
export const deleteTask = (id) => request.delete(`/crawler/tasks/${id}`)
export const pageResources = (params) => request.get('/crawler/resources', { params })
export const getResource = (id) => request.get(`/crawler/resources/${id}`)
export const reviewResource = (id, data) => request.post(`/crawler/resources/${id}/review`, data)
export const pendingCount = () => request.get('/crawler/pending-count')

/* ---------------- 问答 ---------------- */
export const ask = (data) => request.post('/chat/ask', data)
export const mySessions = (params) => request.get('/chat/sessions', { params })
export const createSession = (data) => request.post('/chat/sessions', data)
export const deleteSession = (id) => request.delete(`/chat/sessions/${id}`)
export const sessionMessages = (id) => request.get(`/chat/sessions/${id}/messages`)
export const adminSessions = (params) => request.get('/chat/admin/sessions', { params })
export const adminSessionMessages = (id) => request.get(`/chat/admin/sessions/${id}/messages`)

/* ---------------- 系统 / 统计 ---------------- */
export const health = () => request.get('/health')
export const components = () => request.get('/system/components')
export const statsOverview = () => request.get('/stats/overview')
export const knowledgeHealth = () => request.get('/stats/health')
export const retrievalQuality = () => request.get('/stats/retrieval')
export const getStorage = () => request.get('/system/storage')
export const updateStorage = (data) => request.put('/system/storage', data)

/* ---------------- 个人收藏 ---------------- */
export const myFolders = () => request.get('/favorites/folders')
export const createFolder = (data) => request.post('/favorites/folders', data)
export const renameFolder = (id, data) => request.put(`/favorites/folders/${id}`, data)
export const deleteFolder = (id) => request.delete(`/favorites/folders/${id}`)
export const pageFavorites = (params) => request.get('/favorites', { params })
export const getFavorite = (id) => request.get(`/favorites/${id}`)
export const addFavorite = (data) => request.post('/favorites', data)
export const updateFavorite = (id, data) => request.put(`/favorites/${id}`, data)
export const removeFavorite = (id) => request.delete(`/favorites/${id}`)
export const removeFavoriteByTarget = (targetType, targetId) =>
  request.delete('/favorites/target', { params: { targetType, targetId } })
export const favoriteStatus = (targetType, targetId) =>
  request.get('/favorites/status', { params: { targetType, targetId } })

/* ---------------- 问答大厅 ---------------- */
export const pageHall = (params) => request.get('/hall', { params })
export const hallDetail = (id) => request.get(`/hall/${id}`)
export const hallHotDocs = (limit = 8) => request.get('/hall/hot-docs', { params: { limit } })
export const myHallPosts = (params) => request.get('/hall/my', { params })
export const publishToHall = (data) => request.post('/hall/publish', data)
export const likeHallPost = (id) => request.post(`/hall/${id}/like`)
export const reportHallPost = (id, data) => request.post(`/hall/${id}/report`, data)
export const adminHallPosts = (params) => request.get('/hall/admin/posts', { params })
export const reviewHallPost = (id, data) => request.post(`/hall/admin/${id}/review`, data)
export const changeHallStatus = (id, status) => request.post(`/hall/admin/${id}/status`, null, { params: { status } })
export const hallStats = () => request.get('/hall/admin/stats')
export const hallReports = (limit = 20) => request.get('/hall/admin/reports', { params: { limit } })

/* ---------------- 爬虫控制台（V2） ---------------- */
export const resumeTask = (id) => request.post(`/crawler/tasks/${id}/resume`)
export const taskPages = (id, params) => request.get(`/crawler/tasks/${id}/pages`, { params })
export const taskSummary = (id) => request.get(`/crawler/tasks/${id}/summary`)
export const updateTaskStorageDir = (id, data) => request.put(`/crawler/tasks/${id}/storage-dir`, data)

/* ---------------- 系统迭代日志 ---------------- */
export const listChangeLogs = () => request.get('/changelog')
export const createChangeLog = (data) => request.post('/changelog', data)
export const updateChangeLog = (id, data) => request.put(`/changelog/${id}`, data)
export const deleteChangeLog = (id) => request.delete(`/changelog/${id}`)

/* ---------------- 统计趋势 ---------------- */
export const statsTrends = (days = 14) => request.get('/stats/trends', { params: { days } })

/* ---------------- V2.5：我的房屋 ---------------- */
export const myHouses = () => request.get('/house')
export const saveHouse = (data) => request.post('/house', data)
export const updateHouse = (id, data) => request.put(`/house/${id}`, data)
export const deleteHouse = (id) => request.delete(`/house/${id}`)
export const houseAdvice = (id) => request.post(`/house/${id}/advice`)
export const houseAdviceLatest = (id) => request.get(`/house/${id}/advice/latest`)
export const houseAdviceHistory = (id) => request.get(`/house/${id}/advices`)
export const houseAdviceDetail = (adviceId) => request.get(`/house/advice/${adviceId}`)
export const deleteHouseAdvice = (adviceId) => request.delete(`/house/advice/${adviceId}`)

/* ---------------- V2.5：AI 智能爬虫 ---------------- */
export const smartCrawl = (data) => request.post('/crawler/smart', data)

/* ---------------- V2.7：内置技能与结构化报告 ---------------- */
export const listSkills = () => request.get('/skills')
export const detectSkill = (question) => request.get('/skills/detect', { params: { question } })
export const runSkill = (data) => request.post('/skills/run', data)
export const skillRuns = () => request.get('/skills/runs')
export const skillRunDetail = (id) => request.get(`/skills/runs/${id}`)
export const deleteSkillRun = (id) => request.delete(`/skills/runs/${id}`)
export const skillExportUrl = (id, format = 'md') => `/api/skills/runs/${id}/export?format=${format}`

/* ---------------- 流式问答（SSE） ---------------- */
import { TOKEN_KEY } from '@/utils/request'

function parseMaybeJson(s) {
  try { return JSON.parse(s) } catch (e) { return s }
}

/**
 * 流式提问：fetch + ReadableStream 解析 SSE（EventSource 不支持 POST 与鉴权头）。
 * handlers.sources 在检索完成时回调（先渲染溯源面板），handlers.delta 逐段回调。
 * resolve 值为 done 事件的最终聚合视图。
 */
export function askStream(payload, handlers = {}) {
  return new Promise((resolve, reject) => {
    fetch('/api/chat/ask/stream', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: 'Bearer ' + (localStorage.getItem(TOKEN_KEY) || '')
      },
      body: JSON.stringify(payload)
    }).then(async (resp) => {
      if (!resp.ok) { reject(new Error('HTTP ' + resp.status)); return }
      const reader = resp.body.getReader()
      const decoder = new TextDecoder()
      let buf = ''
      let final = null
      const dispatch = (event, raw) => {
        if (event === 'error') { reject(new Error(parseMaybeJson(raw) || '生成失败')); return true }
        const parsed = parseMaybeJson(raw)
        if (event === 'sources' && handlers.sources) handlers.sources(parsed)
        if (event === 'delta' && handlers.delta) handlers.delta(parsed)
        if (event === 'skill' && handlers.skill) handlers.skill(parsed)
        if (event === 'products' && handlers.products) handlers.products(parsed)
        if (event === 'done') final = parsed
        return false
      }
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buf += decoder.decode(value, { stream: true })
        let idx
        while ((idx = buf.indexOf('\n\n')) >= 0) {
          const block = buf.slice(0, idx)
          buf = buf.slice(idx + 2)
          let event = 'message'
          let data = ''
          for (const line of block.split('\n')) {
            if (line.startsWith('event:')) event = line.slice(6).trim()
            else if (line.startsWith('data:')) {
              data += (data ? '\n' : '') + line.slice(5).replace(/^ /, '')
            }
          }
          if (dispatch(event, data)) return
        }
      }
      resolve(final)
    }).catch(reject)
  })
}

/* ---------------- V2.9：双区域商城 / 站内商品详情 / 业主-商家私聊 ---------------- */
/* 平台商品区：只返回平台商品，每条都带对应平台的可达商品页链接 */
export const mallPlatforms = () => request.get('/mall/platforms')
export const mallPlatformProducts = (params) => request.get('/mall/platform-products', { params })
/* 入驻商家商品区：与商家端同源，含审核 / 上架状态与详情分流模式 */
export const mallMerchants = () => request.get('/mall/merchants')
export const mallMerchantProducts = (params) => request.get('/mall/merchant-products', { params })
export const mallMerchantProductDetail = (id) => request.get(`/mall/merchant-products/${id}`)
/* 一对一私聊：业主与商家共用，服务端按登录身份隔离 */
export const dmStart = (data) => request.post('/dm/conversations', data)
export const dmConversations = () => request.get('/dm/conversations')
export const dmConversation = (id) => request.get(`/dm/conversations/${id}`)
export const dmMessages = (id) => request.get(`/dm/conversations/${id}/messages`)
export const dmSend = (id, data) => request.post(`/dm/conversations/${id}/messages`, data)

/* ---------------- V2.8：商家子系统 ---------------- */
/* 商家端 */
export const applyMerchant = (data) => request.post('/merchant/apply', data)
export const merchantMe = () => request.get('/merchant/me')
export const merchantProducts = () => request.get('/merchant/products')
export const saveMerchantProduct = (data, id) => id ? request.put(`/merchant/products/${id}`, data) : request.post('/merchant/products', data)
export const deleteMerchantProduct = (id) => request.delete(`/merchant/products/${id}`)
export const submitMerchantProduct = (id) => request.post(`/merchant/products/${id}/submit`)
export const toggleMerchantProductSale = (id, onSale) => request.post(`/merchant/products/${id}/sale?onSale=${onSale}`)
export const merchantDashboard = (days = 7) => request.get('/merchant/dashboard', { params: { days } })
export const merchantInsight = (data) => request.post('/merchant/insight', data)
export const merchantInsights = () => request.get('/merchant/insights')
export const merchantAuditLogs = () => request.get('/merchant/audit-logs')
/* 管理端 */
export const adminMerchants = (status) => request.get('/admin/merchants', { params: { status } })
export const auditMerchant = (id, data) => request.post(`/admin/merchants/${id}/audit`, data)
export const toggleMerchant = (id, data) => request.post(`/admin/merchants/${id}/toggle`, data)
export const merchantLogs = (id) => request.get(`/admin/merchants/${id}/logs`)
export const adminProducts = (auditStatus) => request.get('/admin/products', { params: { auditStatus } })
export const auditProduct = (id, data) => request.post(`/admin/products/${id}/audit`, data)
/* 业主端商城（供 Mall.vue / ProductCards.vue import 使用） */
export const mallProducts = (params) => request.get('/mall/products', { params })
export const mallFilters = () => request.get('/mall/filters')
export const trackProductClick = (data) => request.post('/mall/click', data)
