<template>
  <div class="profile-page">
    <!-- 顶部栏：与问答页一致的返回入口 + 账号菜单（含退出登录） -->
    <header class="page-bar">
      <div class="bar-left">
        <el-button text :icon="ArrowLeft" class="back-btn" @click="router.push('/')">返回问答</el-button>
        <span class="bar-title">个人中心</span>
      </div>
      <div class="bar-right">
        <el-button v-if="store.isAdmin" text :icon="Setting" @click="router.push('/admin/dashboard')">管理后台</el-button>
        <UserMenu />
      </div>
    </header>

    <main class="page-body">
      <!-- 账号概要 -->
      <section class="card hero">
        <el-avatar :size="64" class="hero-avatar">{{ initial }}</el-avatar>
        <div class="hero-info">
          <div class="hero-name">
            {{ store.displayName }}
            <el-tag v-for="r in roleNames" :key="r" size="small" effect="plain" class="role-tag">{{ r }}</el-tag>
          </div>
          <div class="hero-sub">
            账号 {{ store.user?.username || '-' }}
            <span class="dot-sep">·</span>
            最近登录 {{ formatTime(store.user?.lastLoginTime) || '首次登录' }}
          </div>
        </div>
        <div class="hero-actions">
          <el-button type="primary" :icon="ChatDotRound" @click="router.push('/')">继续咨询</el-button>
          <el-button :icon="SwitchButton" @click="logout()">退出登录</el-button>
        </div>
      </section>

      <!-- 使用概览 -->
      <section class="stat-row">
        <div class="stat-card">
          <div class="stat-value">{{ sessions.length }}</div>
          <div class="stat-label">咨询会话</div>
        </div>
        <div class="stat-card">
          <div class="stat-value">{{ totalRounds }}</div>
          <div class="stat-label">累计提问（轮）</div>
        </div>
        <div class="stat-card">
          <div class="stat-value">{{ lastActiveText }}</div>
          <div class="stat-label">最近一次咨询</div>
        </div>
      </section>

      <div class="two-col">
        <!-- 账号信息 -->
        <section class="card">
          <h3 class="card-title">账号信息</h3>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="登录账号">{{ store.user?.username || '-' }}</el-descriptions-item>
            <el-descriptions-item label="姓名">{{ store.user?.realName || '-' }}</el-descriptions-item>
            <el-descriptions-item label="角色">{{ roleNames.join(' / ') || '业主用户' }}</el-descriptions-item>
            <el-descriptions-item label="手机号">{{ store.user?.phone || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="邮箱">{{ store.user?.email || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="注册时间">{{ formatTime(store.user?.createTime) || '-' }}</el-descriptions-item>
          </el-descriptions>
          <p class="hint">手机号与邮箱可在下方自助修改；管理员「用户管理」通道仍然保留。</p>
        </section>

        <!-- 修改密码 -->
        <section class="card">
          <h3 class="card-title">修改密码</h3>
          <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" label-width="86px" class="pwd-form">
            <el-form-item label="原密码" prop="oldPassword">
              <el-input v-model="pwdForm.oldPassword" type="password" show-password autocomplete="current-password"
                        placeholder="请输入当前密码" />
            </el-form-item>
            <el-form-item label="新密码" prop="newPassword">
              <el-input v-model="pwdForm.newPassword" type="password" show-password autocomplete="new-password"
                        placeholder="6-32 位，建议字母+数字组合" />
            </el-form-item>
            <el-form-item label="确认密码" prop="confirmPassword">
              <el-input v-model="pwdForm.confirmPassword" type="password" show-password autocomplete="new-password"
                        placeholder="请再次输入新密码" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="savingPwd" @click="submitPassword">保存新密码</el-button>
              <el-button text @click="resetPwdForm">重置</el-button>
            </el-form-item>
          </el-form>
        </section>
      </div>

      <!-- 自助修改联系方式（不发短信：手机号用登录密码，邮箱用邮件验证码） -->
      <section class="card">
        <div class="card-head">
          <h3 class="card-title">修改联系方式</h3>
          <span class="count-tip">手机号不发送短信 · 邮箱需邮件验证码</span>
        </div>
        <el-form ref="contactFormRef" :model="contactForm" :rules="contactRules" label-width="100px"
                 class="contact-form" @keyup.enter="submitContact">
          <el-form-item label="手机号" prop="phone">
            <el-input v-model="contactForm.phone" placeholder="11 位手机号，留空表示清除" clearable />
          </el-form-item>
          <el-form-item label="登录密码" prop="password">
            <el-input v-model="contactForm.password" type="password" show-password
                      placeholder="仅修改手机号时需要填写" autocomplete="current-password" />
          </el-form-item>
          <el-form-item label="新邮箱" prop="email">
            <el-input v-model="contactForm.email" placeholder="绑定邮箱，用于接收验证码与找回密码" />
          </el-form-item>
          <el-form-item label="邮箱验证码" prop="code">
            <div class="code-row">
              <el-input v-model="contactForm.code" placeholder="修改邮箱时必填，6 位" maxlength="6" clearable />
              <el-button :disabled="codeLeft > 0 || sendingCode" :loading="sendingCode" @click="sendEmailCode">
                {{ codeLeft > 0 ? codeLeft + 's 后重发' : '获取验证码' }}
              </el-button>
            </div>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :loading="savingContact" @click="submitContact">保存联系方式</el-button>
            <el-button text @click="resetContactForm">恢复当前值</el-button>
          </el-form-item>
        </el-form>
        <p class="hint">
          安全规则：修改手机号需校验登录密码；修改邮箱需先向「新邮箱」发送验证码，校验通过前不会落库。
          邮箱同时用于登录页的「忘记密码」，请务必填写可正常收信的地址。
        </p>
      </section>

      <!-- 历史咨询 -->
      <section class="card">
        <div class="card-head">
          <h3 class="card-title">我的历史咨询</h3>
          <span class="count-tip">共 {{ sessions.length }} 个会话</span>
        </div>

        <div v-if="loadingSessions" class="empty-block">加载中…</div>
        <div v-else-if="!sessions.length" class="empty-block">
          还没有咨询记录，<el-link type="primary" @click="router.push('/')">去问第一个问题</el-link>
        </div>
        <div v-else class="session-rows">
          <div v-for="s in sessions" :key="s.id" class="session-row">
            <div class="row-main">
              <div class="row-title">{{ s.title }}</div>
              <div class="row-meta">
                {{ formatTime(s.lastTime || s.createTime) }}
                <span class="dot-sep">·</span>
                {{ rounds(s) }} 轮问答
              </div>
            </div>
            <div class="row-actions">
              <el-button size="small" type="primary" plain @click="continueChat(s)">继续咨询</el-button>
              <el-button size="small" text type="danger" @click="removeSession(s)">删除</el-button>
            </div>
          </div>
        </div>
      </section>
    </main>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, ChatDotRound, Setting, SwitchButton } from '@element-plus/icons-vue'
import { changePassword, deleteSession, mySessions, sendBindEmailCode, updateMyProfile } from '@/api'
import { useUserStore } from '@/stores/user'
import { useLogout } from '@/composables/useLogout'
import UserMenu from '@/components/UserMenu.vue'

/**
 * 个人中心：账号信息、密码修改、历史咨询。
 * 历史咨询与问答页共用同一套会话接口，保证"个人中心看到的"和"聊天侧栏看到的"永远一致。
 */
const router = useRouter()
const store = useUserStore()
const { logout } = useLogout()

const sessions = ref([])
const loadingSessions = ref(true)

const initial = computed(() => (store.displayName || '未').slice(0, 1))
const roleNames = computed(() => store.user?.roleNames || ['业主用户'])
const totalRounds = computed(() => sessions.value.reduce((sum, s) => sum + rounds(s), 0))
const lastActiveText = computed(() => {
  const first = sessions.value[0]
  return first ? formatTime(first.lastTime || first.createTime).slice(0, 10) : '暂无'
})

/* ---------------- 修改密码 ---------------- */
const pwdFormRef = ref()
const savingPwd = ref(false)
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

const pwdRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度为 6-32 位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value !== pwdForm.newPassword) {
          callback(new Error('两次输入的新密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

function resetPwdForm() {
  pwdFormRef.value?.resetFields()
}

async function submitPassword() {
  const valid = await pwdFormRef.value?.validate().catch(() => false)
  if (!valid) return
  savingPwd.value = true
  try {
    await changePassword({ oldPassword: pwdForm.oldPassword, newPassword: pwdForm.newPassword })
    resetPwdForm()
    // 密码已变更，建议重新登录，避免旧令牌与新密码状态不一致的观感
    await logout({ confirm: false })
  } finally {
    savingPwd.value = false
  }
}

/* ---------------- 自助修改联系方式 ---------------- */
const contactFormRef = ref()
const savingContact = ref(false)
const sendingCode = ref(false)
const codeLeft = ref(0)
let codeTimer = null

const contactForm = reactive({ phone: '', email: '', code: '', password: '' })
const contactRules = {
  phone: [{ pattern: /^$|^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }],
  email: [
    { required: true, message: '请填写绑定邮箱（不可清空）', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ]
}

function resetContactForm() {
  contactForm.phone = store.user?.phone || ''
  contactForm.email = store.user?.email || ''
  contactForm.code = ''
  contactForm.password = ''
  contactFormRef.value?.clearValidate()
}

function stopCodeTimer() {
  if (codeTimer) {
    clearInterval(codeTimer)
    codeTimer = null
  }
}

onBeforeUnmount(stopCodeTimer)

async function sendEmailCode() {
  if (!contactForm.email.trim()) {
    ElMessage.warning('请先填写新邮箱')
    return
  }
  try {
    await contactFormRef.value.validateField('email')
  } catch (e) {
    return
  }
  sendingCode.value = true
  try {
    await sendBindEmailCode(contactForm.email.trim())
    ElMessage.success('验证码已发送，请查收新邮箱')
    stopCodeTimer()
    codeLeft.value = 60
    codeTimer = setInterval(() => {
      codeLeft.value -= 1
      if (codeLeft.value <= 0) stopCodeTimer()
    }, 1000)
  } finally {
    sendingCode.value = false
  }
}

async function submitContact() {
  const valid = await contactFormRef.value?.validate().catch(() => false)
  if (!valid) return
  const phoneChanged = (contactForm.phone || '') !== (store.user?.phone || '')
  const emailChanged = (contactForm.email || '').trim().toLowerCase() !==
    (store.user?.email || '').trim().toLowerCase()
  if (!phoneChanged && !emailChanged) {
    ElMessage.info('联系方式没有变化')
    return
  }
  if (phoneChanged && !contactForm.password) {
    ElMessage.warning('修改手机号需填写登录密码')
    return
  }
  if (emailChanged && !contactForm.code.trim()) {
    ElMessage.warning('请先获取并填写新邮箱的验证码')
    return
  }
  savingContact.value = true
  try {
    await updateMyProfile({
      phone: contactForm.phone || '',
      email: contactForm.email || '',
      code: contactForm.code || '',
      password: contactForm.password || ''
    })
    await store.refresh()
    resetContactForm()
    ElMessage.success('联系方式已更新，账号信息已同步')
  } finally {
    savingContact.value = false
  }
}

/* ---------------- 历史咨询 ---------------- */
onMounted(async () => {
  try {
    // 刷新一次用户信息，保证"最近登录"等字段是最新的
    await store.refresh()
  } catch (e) {
    // 令牌失效时由请求拦截器统一跳转登录页
  }
  resetContactForm()
  await loadSessions()
})

async function loadSessions() {
  loadingSessions.value = true
  try {
    sessions.value = await mySessions()
  } finally {
    loadingSessions.value = false
  }
}

/** 跳回问答页并自动打开该会话（问答页监听 ?session=） */
function continueChat(session) {
  router.push({ path: '/', query: { session: session.id } })
}

async function removeSession(session) {
  try {
    await ElMessageBox.confirm(`确定删除会话「${session.title}」吗？删除后不可恢复。`, '删除会话', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch (e) {
    return
  }
  await deleteSession(session.id)
  ElMessage.success('已删除')
  await loadSessions()
}

function rounds(session) {
  return Math.max(1, Math.round((session.messageCount || 0) / 2))
}

function formatTime(time) {
  if (!time) return ''
  return String(time).replace('T', ' ').slice(0, 16)
}
</script>

<style scoped>
.profile-page {
  min-height: 100vh;
  background: var(--bg);
}

.page-bar {
  position: sticky;
  top: 0;
  z-index: 10;
  height: 62px;
  padding: 0 22px;
  background: #fff;
  border-bottom: 1px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.bar-left,
.bar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.bar-title {
  font-size: 16px;
  font-weight: 600;
}

.page-body {
  max-width: 1100px;
  margin: 0 auto;
  padding: 22px 22px 40px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 14px;
  padding: 18px 20px;
}

.card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 6px;
}

.card-title {
  margin: 0 0 14px;
  font-size: 14.5px;
  font-weight: 600;
}

.card-head .card-title {
  margin-bottom: 0;
}

.count-tip {
  font-size: 12px;
  color: var(--ink-3);
}

/* 概要卡 */
.hero {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.hero-avatar {
  background: var(--brand);
  color: #fff;
  font-size: 24px;
}

.hero-info {
  flex: 1;
  min-width: 180px;
}

.hero-name {
  font-size: 18px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.role-tag {
  font-size: 11px;
}

.hero-sub {
  margin-top: 6px;
  font-size: 12.5px;
  color: var(--ink-3);
}

.dot-sep {
  margin: 0 6px;
  color: var(--line-strong, #d8d3cc);
}

.hero-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

/* 统计卡 */
.stat-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.stat-card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 14px;
  padding: 16px 18px;
}

.stat-value {
  font-size: 22px;
  font-weight: 700;
  color: var(--brand);
}

.stat-label {
  margin-top: 4px;
  font-size: 12.5px;
  color: var(--ink-3);
}

/* 两列区 */
.two-col {
  display: grid;
  grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.hint {
  margin: 12px 0 0;
  font-size: 11.5px;
  color: var(--ink-3);
  line-height: 1.7;
}

.pwd-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

.contact-form {
  max-width: 620px;
  margin-top: 6px;
}

.contact-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

.code-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.code-row .el-button {
  flex-shrink: 0;
  width: 118px;
}

/* 历史咨询列表 */
.session-rows {
  margin-top: 8px;
  border-top: 1px solid var(--line);
}

.session-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 2px;
  border-bottom: 1px solid var(--line);
}

.session-row:last-child {
  border-bottom: none;
}

.row-main {
  flex: 1;
  min-width: 0;
}

.row-title {
  font-size: 13.5px;
  color: var(--ink-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-meta {
  margin-top: 3px;
  font-size: 11.5px;
  color: var(--ink-3);
}

.row-actions {
  display: flex;
  gap: 4px;
  flex-shrink: 0;
}

.empty-block {
  padding: 26px 0;
  text-align: center;
  color: var(--ink-3);
  font-size: 13px;
}

/* ---------------- 移动端 ---------------- */
@media (max-width: 820px) {
  .page-bar {
    height: 56px;
    padding: 0 12px;
  }

  .bar-title {
    font-size: 15px;
  }

  .page-body {
    padding: 14px 12px 28px;
    gap: 12px;
  }

  .card {
    padding: 14px;
    border-radius: 12px;
  }

  .stat-row {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }

  .stat-card {
    padding: 12px 10px;
    border-radius: 12px;
  }

  .stat-value {
    font-size: 17px;
  }

  .stat-label {
    font-size: 11px;
  }

  .two-col {
    grid-template-columns: 1fr;
    gap: 12px;
  }

  .hero {
    gap: 12px;
  }

  .hero-actions {
    width: 100%;
  }

  .hero-actions :deep(.el-button) {
    flex: 1;
  }

  .session-row {
    align-items: flex-start;
    flex-direction: column;
    gap: 8px;
  }

  .row-actions {
    width: 100%;
    justify-content: flex-end;
  }
}
</style>
