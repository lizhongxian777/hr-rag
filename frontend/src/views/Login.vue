<template>
  <div class="login-page">
    <!-- 左侧品牌区：说明系统定位，答辩演示时第一眼就能讲清"解决什么问题" -->
    <section class="brand-panel">
      <div class="brand-inner">
        <div class="logo">家装规范<br />智能助手</div>
        <p class="slogan">基于 RAG 的家装全流程知识库问答系统</p>
        <ul class="points">
          <li><el-icon><Document /></el-icon> 国标与施工规范私有知识库，人工审核后入库</li>
          <li><el-icon><Search /></el-icon> BM25 + 向量混合检索，CrossEncoder 重排</li>
          <li><el-icon><Link /></el-icon> 每条回答附带规范原文溯源，拒绝"张口就来"</li>
        </ul>
        <p class="notice">仅用于毕业设计学习研究 · 采集内容须人工复核</p>
      </div>
    </section>

    <!-- 右侧表单：登录 / 注册户主 / 忘记密码 三态，均在登录页内完成 -->
    <section class="form-panel">
      <div class="form-card">
        <h1>{{ title }}</h1>
        <p class="sub">{{ subtitle }}</p>

        <!-- ---------------- 登录 ---------------- -->
        <el-form v-if="mode === 'login'" ref="loginFormRef" :model="loginForm" :rules="loginRules"
                 size="large" @keyup.enter="submitLogin">
          <el-form-item prop="username">
            <el-input v-model="loginForm.username" placeholder="请输入账号" :prefix-icon="User" clearable />
          </el-form-item>
          <el-form-item prop="password">
            <el-input v-model="loginForm.password" type="password" placeholder="请输入密码"
                      :prefix-icon="Lock" show-password />
          </el-form-item>
          <el-button type="primary" class="submit" :loading="loading" @click="submitLogin">登录</el-button>
        </el-form>

        <div v-if="mode === 'login'" class="switch-row">
          <el-link type="primary" underline="never" @click="switchMode('register')">注册户主账号</el-link>
          <el-link type="info" underline="never" @click="switchMode('forgot')">忘记密码？</el-link>
        </div>

        <div v-if="mode === 'login'" class="demo">
          <span class="demo-title">演示账号（密码均为 123456，点击自动填入）</span>
          <div class="demo-list">
            <el-tag v-for="item in demoAccounts" :key="item.username" class="demo-tag" effect="plain"
                    @click="fill(item)">
              {{ item.label }}：{{ item.username }}
            </el-tag>
          </div>
          <!-- V2.9：商家演示账号一键直达商家工作台，明确标注角色，无需再手动点登录 -->
          <button type="button" class="merchant-quick" :disabled="loading" @click="quickMerchantLogin">
            <span class="mq-role">入驻商家</span>
            <span class="mq-account">merchant</span>
            <span class="mq-go">点击进入商家端 →</span>
          </button>
          <div class="demo-hint">该账号绑定「筑家建材示范店」，可管理自己的商品与业主会话</div>
        </div>

        <!-- ---------------- 注册户主 ---------------- -->
        <el-form v-else-if="mode === 'register'" ref="regFormRef" :model="regForm" :rules="regRules"
                 size="default" label-position="top" class="compact-form" @keyup.enter="submitRegister">
          <el-form-item label="登录账号" prop="username">
            <el-input v-model="regForm.username" placeholder="3-50 位，用于登录" clearable />
          </el-form-item>
          <el-form-item label="姓名" prop="realName">
            <el-input v-model="regForm.realName" placeholder="选填，默认使用账号名" clearable />
          </el-form-item>
          <el-form-item label="手机号" prop="phone">
            <el-input v-model="regForm.phone" placeholder="选填，11 位手机号（不发送短信）" clearable />
          </el-form-item>
          <el-form-item label="邮箱" prop="email">
            <el-input v-model="regForm.email" placeholder="用于接收验证码与找回密码" clearable />
          </el-form-item>
          <el-form-item label="邮箱验证码" prop="code">
            <div class="code-row">
              <el-input v-model="regForm.code" placeholder="6 位验证码" maxlength="6" clearable />
              <el-button :disabled="codeLeft > 0 || sending" :loading="sending" @click="sendRegisterCode">
                {{ codeLeft > 0 ? codeLeft + 's 后重发' : '获取验证码' }}
              </el-button>
            </div>
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="regForm.password" type="password" show-password placeholder="6-32 位" />
          </el-form-item>
          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input v-model="regForm.confirmPassword" type="password" show-password placeholder="请再次输入密码" />
          </el-form-item>
          <el-button type="primary" class="submit" :loading="loading" @click="submitRegister">注册并成为户主</el-button>
        </el-form>

        <!-- ---------------- 忘记密码 ---------------- -->
        <el-form v-else ref="forgotFormRef" :model="forgotForm" :rules="forgotRules"
                 size="default" label-position="top" class="compact-form" @keyup.enter="submitForgot">
          <template v-if="forgotStep === 1">
            <el-alert type="info" :closable="false" show-icon class="step-tip"
                      title="请输入账号及其已绑定的邮箱，验证码将发送到该邮箱" />
            <el-form-item label="登录账号" prop="username">
              <el-input v-model="forgotForm.username" placeholder="请输入账号" clearable />
            </el-form-item>
            <el-form-item label="绑定邮箱" prop="email">
              <el-input v-model="forgotForm.email" placeholder="请输入注册/已绑定的邮箱" clearable />
            </el-form-item>
            <el-form-item label="邮箱验证码" prop="code">
              <div class="code-row">
                <el-input v-model="forgotForm.code" placeholder="6 位验证码" maxlength="6" clearable />
                <el-button :disabled="codeLeft > 0 || sending" :loading="sending" @click="sendForgotCode">
                  {{ codeLeft > 0 ? codeLeft + 's 后重发' : '获取验证码' }}
                </el-button>
              </div>
            </el-form-item>
            <el-button type="primary" class="submit" :loading="loading" @click="verifyForgotCode">
              下一步：设置新密码
            </el-button>
          </template>
          <template v-else>
            <el-alert type="success" :closable="false" show-icon class="step-tip"
                      title="验证码校验通过，请设置新密码（10 分钟内有效）" />
            <el-form-item label="新密码" prop="newPassword">
              <el-input v-model="forgotForm.newPassword" type="password" show-password placeholder="6-32 位" />
            </el-form-item>
            <el-form-item label="确认新密码" prop="confirmPassword">
              <el-input v-model="forgotForm.confirmPassword" type="password" show-password
                        placeholder="请再次输入新密码" />
            </el-form-item>
            <el-button type="primary" class="submit" :loading="loading" @click="resetForgotPassword">
              完成重置并回到登录
            </el-button>
          </template>
        </el-form>

        <div v-if="mode !== 'login'" class="switch-row back-row">
          <el-link type="info" underline="never" @click="switchMode('login')">← 返回登录</el-link>
        </div>

        <!-- V2.8：商家入驻申请入口（匿名可访问） -->
        <div class="merchant-entry">
          <span>是家装建材商家？</span>
          <el-link type="primary" underline="never" @click="openMerchantApply">申请商家入驻</el-link>
        </div>
      </div>
    </section>

    <!-- V2.8：商家入驻申请弹窗 -->
    <el-dialog v-model="merchantApplyVisible" title="商家入驻申请" width="560px" @closed="resetMerchantApply">
      <el-alert type="info" :closable="false" show-icon class="step-tip"
                title="提交后由平台管理员审核；审核通过并开通账号后即可登录商家工作台。无需登录即可申请。" />
      <el-form ref="merchantApplyRef" :model="merchantApplyForm" :rules="merchantApplyRules"
               label-position="top" class="compact-form">
        <el-form-item label="企业名称" prop="name">
          <el-input v-model="merchantApplyForm.name" placeholder="营业执照上的企业全称" clearable />
        </el-form-item>
        <el-form-item label="统一社会信用代码" prop="creditCode">
          <el-input v-model="merchantApplyForm.creditCode" placeholder="18 位统一社会信用代码" clearable />
        </el-form-item>
        <el-form-item label="主营品类" prop="category">
          <el-input v-model="merchantApplyForm.category" placeholder="如：防水材料 / 瓷砖 / 全屋定制" clearable />
        </el-form-item>
        <el-form-item label="联系人" prop="contactName">
          <el-input v-model="merchantApplyForm.contactName" placeholder="业务联系人姓名" clearable />
        </el-form-item>
        <el-form-item label="联系电话" prop="contactPhone">
          <el-input v-model="merchantApplyForm.contactPhone" placeholder="11 位手机号" clearable />
        </el-form-item>
        <el-form-item label="联系邮箱" prop="contactEmail">
          <el-input v-model="merchantApplyForm.contactEmail" placeholder="用于接收审核结果" clearable />
        </el-form-item>
        <el-form-item label="企业简介" prop="intro">
          <el-input v-model="merchantApplyForm.intro" type="textarea" :rows="3"
                    placeholder="简要介绍经营范围、服务区域与主营品牌" />
        </el-form-item>
        <el-form-item label="资质文件链接" prop="qualificationUrl">
          <el-input v-model="merchantApplyForm.qualificationUrl" placeholder="营业执照 / 资质证书的可访问 URL" clearable />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="merchantApplyVisible = false">取消</el-button>
        <el-button type="primary" :loading="merchantApplying" @click="submitMerchantApply">提交申请</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Lock, User } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import {
  applyMerchant, forgotReset, forgotSend, forgotVerify, register, sendCode
} from '@/api'

const router = useRouter()
const route = useRoute()
const store = useUserStore()

const mode = ref('login') // login | register | forgot
const forgotStep = ref(1) // 1=账号+邮箱+验证码 2=设置新密码
const loading = ref(false)
const sending = ref(false)
const codeLeft = ref(0)
let timer = null

const title = computed(() => ({ login: '登录', register: '注册户主账号', forgot: '找回密码' })[mode.value])
const subtitle = computed(() => ({
  login: '业主咨询 / 知识库管理后台',
  register: '注册后即为「户主」，可使用问答、我的房屋与收藏',
  forgot: '通过已绑定邮箱的验证码重置密码，不自动登录'
})[mode.value])

/* ---------------- 登录 ---------------- */
const loginFormRef = ref()
const loginForm = reactive({ username: '', password: '' })
const loginRules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}
const demoAccounts = [
  { label: '业主', username: 'owner' },
  { label: '知识库管理员', username: 'kbadmin' },
  { label: '超级管理员', username: 'admin' }
]
/** V2.9：商家演示账号（角色 MERCHANT，登录后由 submitLogin 自动跳 /merchant） */
const MERCHANT_DEMO = { label: '入驻商家', username: 'merchant' }

function fill(item) {
  loginForm.username = item.username
  loginForm.password = '123456'
}

/** 一键使用商家演示账号：填入凭据后直接登录，进入商家工作台 */
async function quickMerchantLogin() {
  if (loading.value) return
  fill(MERCHANT_DEMO)
  await submitLogin()
}

async function submitLogin() {
  if (!(await validateForm(loginFormRef))) return
  loading.value = true
  try {
    await store.login({ ...loginForm })
    ElMessage.success('登录成功')
    // V2.8：商家账号登录后直接进入商家工作台，其余保持原跳转逻辑
    if (store.isMerchant) {
      router.push('/merchant')
    } else {
      const redirect = route.query.redirect
      router.replace(redirect || (store.isAdmin ? '/admin/dashboard' : '/'))
    }
  } finally {
    loading.value = false
  }
}

/* ---------------- 注册 ---------------- */
const regFormRef = ref()
const regForm = reactive({
  username: '', realName: '', phone: '', email: '', code: '', password: '', confirmPassword: ''
})
const regRules = {
  username: [
    { required: true, message: '请输入登录账号', trigger: 'blur' },
    { min: 3, max: 50, message: '账号长度 3-50 位', trigger: 'blur' }
  ],
  phone: [{ pattern: /^$|^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }],
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  code: [{ required: true, message: '请输入邮箱验证码', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度 6-32 位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    { validator: (r, v, cb) => (v === regForm.password ? cb() : cb(new Error('两次输入的密码不一致'))), trigger: 'blur' }
  ]
}

/* ---------------- 忘记密码 ---------------- */
const forgotFormRef = ref()
const forgotForm = reactive({
  username: '', email: '', code: '', resetToken: '', newPassword: '', confirmPassword: ''
})
const forgotRules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  email: [
    { required: true, message: '请输入绑定邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  code: [{ required: true, message: '请输入邮箱验证码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度 6-32 位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (r, v, cb) => (v === forgotForm.newPassword ? cb() : cb(new Error('两次输入的新密码不一致'))),
      trigger: 'blur'
    }
  ]
}

/* ---------------- 公共交互 ---------------- */
/** Element Plus 校验不通过时 validate() 会 reject，统一吞掉，避免产生未捕获异常 */
async function validateForm(formRef) {
  try {
    await formRef.value.validate()
    return true
  } catch (e) {
    return false
  }
}

function switchMode(next) {
  mode.value = next
  forgotStep.value = 1
  loading.value = false
  stopCountdown()
  codeLeft.value = 0
}

function stopCountdown() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
}

function startCountdown() {
  stopCountdown()
  codeLeft.value = 60
  timer = setInterval(() => {
    codeLeft.value -= 1
    if (codeLeft.value <= 0) stopCountdown()
  }, 1000)
}

onBeforeUnmount(stopCountdown)

async function sendRegisterCode() {
  try {
    await regFormRef.value.validateField('email')
  } catch (e) {
    return
  }
  sending.value = true
  try {
    await sendCode({ scene: 'REGISTER', target: regForm.email.trim() })
    ElMessage.success('验证码已发送，请在 10 分钟内查收邮件')
    startCountdown()
  } finally {
    sending.value = false
  }
}

async function sendForgotCode() {
  try {
    await forgotFormRef.value.validateField('username')
    await forgotFormRef.value.validateField('email')
  } catch (e) {
    return
  }
  sending.value = true
  try {
    await forgotSend({
      scene: 'RESET_PASSWORD',
      username: forgotForm.username.trim(),
      target: forgotForm.email.trim()
    })
    ElMessage.success('若账号与绑定邮箱匹配，验证码已发送，请查收邮件')
    startCountdown()
  } finally {
    sending.value = false
  }
}

async function submitRegister() {
  if (!(await validateForm(regFormRef))) return
  loading.value = true
  try {
    await register({
      username: regForm.username.trim(),
      password: regForm.password,
      confirmPassword: regForm.confirmPassword,
      realName: regForm.realName || '',
      phone: regForm.phone || '',
      email: regForm.email.trim(),
      code: regForm.code.trim()
    })
    ElMessage.success('注册成功，请使用新账号登录')
    const username = regForm.username.trim()
    Object.assign(regForm, {
      username: '', realName: '', phone: '', email: '', code: '', password: '', confirmPassword: ''
    })
    loginForm.username = username
    loginForm.password = ''
    switchMode('login')
  } finally {
    loading.value = false
  }
}

async function verifyForgotCode() {
  if (!(await validateForm(forgotFormRef))) return
  loading.value = true
  try {
    const res = await forgotVerify({
      username: forgotForm.username.trim(),
      email: forgotForm.email.trim(),
      code: forgotForm.code.trim()
    })
    forgotForm.resetToken = res.resetToken
    forgotStep.value = 2
    ElMessage.success('验证通过，请设置新密码')
  } finally {
    loading.value = false
  }
}

async function resetForgotPassword() {
  try {
    await forgotFormRef.value.validateField('newPassword')
    await forgotFormRef.value.validateField('confirmPassword')
  } catch (e) {
    return
  }
  loading.value = true
  try {
    await forgotReset({
      username: forgotForm.username.trim(),
      email: forgotForm.email.trim(),
      resetToken: forgotForm.resetToken,
      newPassword: forgotForm.newPassword,
      confirmPassword: forgotForm.confirmPassword
    })
    ElMessage.success('密码已重置，请重新登录')
    loginForm.username = forgotForm.username.trim()
    loginForm.password = ''
    Object.assign(forgotForm, {
      username: '', email: '', code: '', resetToken: '', newPassword: '', confirmPassword: ''
    })
    switchMode('login')
  } finally {
    loading.value = false
  }
}

/** 找回密码表单回车提交：按当前步骤分发，模板事件必须指向真实存在的函数 */
function submitForgot() {
  if (loading.value) return
  return forgotStep.value === 1 ? verifyForgotCode() : resetForgotPassword()
}

/* ---------------- V2.8：商家入驻申请（匿名可访问） ---------------- */
const merchantApplyVisible = ref(false)
const merchantApplying = ref(false)
const merchantApplyRef = ref()
const merchantApplyForm = reactive({
  name: '', creditCode: '', category: '', contactName: '',
  contactPhone: '', contactEmail: '', intro: '', qualificationUrl: ''
})
const merchantApplyRules = {
  name: [{ required: true, message: '请输入企业名称', trigger: 'blur' }],
  creditCode: [{ required: true, message: '请输入统一社会信用代码', trigger: 'blur' }],
  category: [{ required: true, message: '请输入主营品类', trigger: 'blur' }],
  contactName: [{ required: true, message: '请输入联系人', trigger: 'blur' }],
  contactPhone: [
    { required: true, message: '请输入联系电话', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }
  ],
  contactEmail: [
    { required: true, message: '请输入联系邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ]
}

function openMerchantApply() {
  merchantApplyVisible.value = true
}

function resetMerchantApply() {
  Object.assign(merchantApplyForm, {
    name: '', creditCode: '', category: '', contactName: '',
    contactPhone: '', contactEmail: '', intro: '', qualificationUrl: ''
  })
  merchantApplyRef.value?.clearValidate()
}

async function submitMerchantApply() {
  if (!(await validateForm(merchantApplyRef))) return
  merchantApplying.value = true
  try {
    await applyMerchant({ ...merchantApplyForm })
    ElMessage.success('申请已提交，等待管理员审核')
    merchantApplyVisible.value = false
    resetMerchantApply()
  } finally {
    merchantApplying.value = false
  }
}
</script>

<style scoped>
.merchant-entry {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px dashed var(--line);
  text-align: center;
  font-size: 12.5px;
  color: var(--ink-3);
}

.login-page {
  display: flex;
  height: 100vh;
  background: #fff;
}

.brand-panel {
  flex: 1.15;
  color: #fff;
  background: linear-gradient(135deg, #8a5320 0%, #b9722f 45%, #d89a5b 100%);
  display: flex;
  align-items: center;
  padding: 0 8%;
  position: relative;
  overflow: hidden;
}

.brand-panel::after {
  content: '';
  position: absolute;
  width: 520px;
  height: 520px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.08);
  right: -160px;
  bottom: -180px;
}

.brand-inner {
  position: relative;
  z-index: 1;
  max-width: 460px;
}

.logo {
  font-size: 40px;
  font-weight: 700;
  line-height: 1.25;
  letter-spacing: 2px;
}

.slogan {
  margin: 18px 0 30px;
  font-size: 15px;
  opacity: 0.9;
}

.points {
  list-style: none;
  padding: 0;
  margin: 0;
}

.points li {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  padding: 10px 0;
  border-bottom: 1px solid rgba(255, 255, 255, 0.18);
}

.notice {
  margin-top: 26px;
  font-size: 12px;
  opacity: 0.75;
}

.form-panel {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: #fbfaf8;
  overflow-y: auto;
}

.form-card {
  width: 100%;
  max-width: 400px;
  padding: 8px 0;
}

h1 {
  margin: 0;
  font-size: 28px;
  font-weight: 600;
}

.sub {
  margin: 8px 0 24px;
  color: var(--ink-3);
  font-size: 13px;
}

.submit {
  width: 100%;
  height: 44px;
  font-size: 15px;
  background: var(--brand);
  border-color: var(--brand);
}

.submit:hover {
  background: var(--brand-dark);
  border-color: var(--brand-dark);
}

.switch-row {
  display: flex;
  justify-content: space-between;
  margin-top: 14px;
  font-size: 13px;
}

.back-row {
  justify-content: flex-start;
}

.demo {
  margin-top: 24px;
  padding-top: 18px;
  border-top: 1px dashed var(--line);
}

.demo-title {
  font-size: 12px;
  color: var(--ink-3);
}

.demo-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.demo-tag {
  cursor: pointer;
}

/* V2.9：商家演示账号单独成行，蓝青色与商家工作台主色一致，强调「角色 + 一键进入」 */
.merchant-quick {
  width: 100%;
  margin-top: 12px;
  padding: 10px 12px;
  display: flex;
  align-items: center;
  gap: 8px;
  border: 1px solid #9ecfdd;
  border-radius: 9px;
  background: #f0f9fc;
  color: #175f78;
  font-size: 13px;
  cursor: pointer;
  transition: all 0.15s;
}
.merchant-quick:hover:not(:disabled) {
  border-color: #1f6f8b;
  background: #e2f3f9;
  transform: translateY(-1px);
}
.merchant-quick:disabled { opacity: 0.6; cursor: wait; }
.mq-role {
  font-size: 11.5px;
  font-weight: 700;
  color: #fff;
  background: #1f6f8b;
  border-radius: 5px;
  padding: 2px 8px;
}
.mq-account { font-weight: 600; font-family: var(--font-mono, monospace); }
.mq-go { margin-left: auto; font-size: 12px; font-weight: 600; }
.demo-hint { margin-top: 7px; font-size: 11.5px; color: var(--ink-3); line-height: 1.5; }

.compact-form :deep(.el-form-item) {
  margin-bottom: 12px;
}

.compact-form :deep(.el-form-item__label) {
  padding-bottom: 2px;
  font-size: 12.5px;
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

.step-tip {
  margin-bottom: 14px;
  line-height: 1.5;
}

@media (max-width: 900px) {
  .brand-panel {
    display: none;
  }
}
</style>
