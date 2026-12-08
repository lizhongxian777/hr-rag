<template>
  <div class="page-card">
    <div class="toolbar">
      <el-select v-model="status" placeholder="全部状态" clearable style="width: 160px" @change="load">
        <el-option v-for="(label, key) in statusMap" :key="key" :label="label" :value="key" />
      </el-select>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <span class="tip">共 {{ rows.length }} 条入驻申请</span>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="企业名称" min-width="190">
        <template #default="{ row }">
          <div class="cell-title">{{ row.name }}</div>
          <div class="cell-sub">{{ row.creditCode }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="category" label="主营品类" width="130" />
      <el-table-column label="联系人" width="160">
        <template #default="{ row }">
          <div>{{ row.contactName || '-' }}</div>
          <div class="cell-sub">{{ row.contactPhone }}</div>
          <div class="cell-sub">{{ row.contactEmail }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag size="small" :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="申请时间" width="170" />
      <el-table-column label="操作" width="290" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="openAudit(row)">审核</el-button>
          <el-button size="small" link :type="row.status === 'DISABLED' ? 'success' : 'warning'"
                     :disabled="row.status !== 'APPROVED' && row.status !== 'DISABLED'"
                     @click="doToggle(row)">
            {{ row.status === 'DISABLED' ? '启用' : '停用' }}
          </el-button>
          <el-button size="small" link type="info" @click="openLogs(row)">审核日志</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 入驻审核弹窗 -->
    <el-dialog v-model="auditVisible" title="商家入驻审核" width="520px" @closed="resetAudit">
      <p class="dialog-tip">{{ current?.name }}</p>
      <el-radio-group v-model="auditForm.pass">
        <el-radio :value="true">通过</el-radio>
        <el-radio :value="false">驳回</el-radio>
      </el-radio-group>
      <el-input v-model="auditForm.reason" type="textarea" :rows="3" class="mt"
                placeholder="审核意见 / 驳回原因（驳回时必填）" />

      <template v-if="auditForm.pass">
        <el-divider content-position="left">通过并创建商家账号</el-divider>
        <el-switch v-model="auditForm.createAccount" active-text="同时创建登录账号" />
        <el-form v-if="auditForm.createAccount" :model="auditForm" label-width="80px" class="mt">
          <el-form-item label="登录账号">
            <el-input v-model="auditForm.username" placeholder="为商家设置登录用户名" clearable />
          </el-form-item>
          <el-form-item label="初始密码">
            <el-input v-model="auditForm.password" type="password" show-password
                      placeholder="初始登录密码" clearable />
          </el-form-item>
        </el-form>
      </template>

      <template #footer>
        <el-button @click="auditVisible = false">取消</el-button>
        <el-button type="primary" :loading="auditing" @click="submitAudit">提交审核</el-button>
      </template>
    </el-dialog>

    <!-- 审核日志抽屉 -->
    <el-drawer v-model="logsVisible" size="46%" :title="`审核日志 · ${current?.name || ''}`">
      <el-empty v-if="!logs.length" description="暂无审核日志" />
      <el-timeline v-else>
        <el-timeline-item v-for="log in logs" :key="log.id" :timestamp="log.createTime" placement="top"
                          :type="statusType(log.toStatus)">
          <div class="log-item">
            <div class="log-title">{{ actionLabel(log.action) }}</div>
            <div class="log-sub">{{ statusLabel(log.fromStatus) }} → {{ statusLabel(log.toStatus) }}</div>
            <div v-if="log.reason" class="log-reason">原因：{{ log.reason }}</div>
            <div v-if="log.operatorId" class="log-sub">操作人 ID：{{ log.operatorId }}</div>
          </div>
        </el-timeline-item>
      </el-timeline>
    </el-drawer>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { adminMerchants, auditMerchant, merchantLogs, toggleMerchant } from '@/api'

const statusMap = {
  PENDING: '待审核',
  APPROVED: '已通过',
  REJECTED: '已驳回',
  DISABLED: '已停用'
}
const ACTION_MAP = {
  APPLY: '提交入驻申请',
  APPROVE: '审核通过',
  REJECT: '审核驳回',
  DISABLE: '停用账号',
  ENABLE: '启用账号',
  CREATE_ACCOUNT: '创建商家账号'
}

const rows = ref([])
const loading = ref(false)
const status = ref('')

const auditVisible = ref(false)
const auditing = ref(false)
const current = ref(null)
const auditForm = reactive({
  pass: true, reason: '', createAccount: false, username: '', password: ''
})

const logsVisible = ref(false)
const logs = ref([])

function statusLabel(s) {
  return statusMap[s] || s || '-'
}

function statusType(s) {
  return { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', DISABLED: 'info' }[s] || 'info'
}

function actionLabel(a) {
  return ACTION_MAP[a] || a || '状态变更'
}

onMounted(load)

async function load() {
  loading.value = true
  try {
    const list = await adminMerchants(status.value || undefined)
    rows.value = Array.isArray(list) ? list : []
  } finally {
    loading.value = false
  }
}

function resetAudit() {
  Object.assign(auditForm, {
    pass: true, reason: '', createAccount: false, username: '', password: ''
  })
  current.value = null
}

function openAudit(row) {
  resetAudit()
  current.value = row
  auditVisible.value = true
}

async function submitAudit() {
  if (!auditForm.pass && !auditForm.reason.trim()) {
    ElMessage.warning('驳回时请填写驳回原因')
    return
  }
  const createAccount = auditForm.pass && auditForm.createAccount
  if (createAccount && (!auditForm.username.trim() || !auditForm.password)) {
    ElMessage.warning('创建商家账号时请填写登录账号与初始密码')
    return
  }
  const body = {
    pass: auditForm.pass,
    reason: auditForm.reason.trim(),
    createAccount
  }
  if (createAccount) {
    body.username = auditForm.username.trim()
    body.password = auditForm.password
  }
  auditing.value = true
  try {
    await auditMerchant(current.value.id, body)
    ElMessage.success(auditForm.pass ? '审核通过' : '已驳回')
    auditVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(e.message || '审核失败')
  } finally {
    auditing.value = false
  }
}

async function doToggle(row) {
  const enabled = row.status === 'DISABLED'
  await ElMessageBox.confirm(
    enabled
      ? `确认启用「${row.name}」的商家账号？`
      : `确认停用「${row.name}」的商家账号？停用后其商品将不可见。`,
    enabled ? '启用商家' : '停用商家',
    { type: 'warning' }
  )
  await toggleMerchant(row.id, { enabled })
  ElMessage.success(enabled ? '已启用' : '已停用')
  load()
}

async function openLogs(row) {
  current.value = row
  logsVisible.value = true
  try {
    const list = await merchantLogs(row.id)
    logs.value = Array.isArray(list) ? list : []
  } catch (e) {
    logs.value = []
  }
}
</script>

<style scoped>
.toolbar .spacer {
  flex: 1;
}

.tip {
  font-size: 12px;
  color: var(--ink-3);
}

.cell-title {
  font-weight: 600;
  font-size: 13.5px;
}

.cell-sub {
  font-size: 12px;
  color: var(--ink-3);
  margin-top: 2px;
}

.dialog-tip {
  margin: 0 0 12px;
  font-weight: 600;
}

.mt {
  margin-top: 14px;
}

.log-item {
  font-size: 13px;
}

.log-title {
  font-weight: 600;
  margin-bottom: 4px;
}

.log-sub {
  font-size: 12px;
  color: var(--ink-3);
  margin-top: 2px;
}

.log-reason {
  font-size: 12px;
  color: #e03131;
  margin-top: 4px;
}
</style>
