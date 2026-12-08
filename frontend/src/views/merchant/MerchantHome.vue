<template>
  <div>
    <div class="page-head">
      <div>
        <h2 class="page-title">工作台概览</h2>
        <p class="page-desc">查看入驻资质、审核留痕与商品概况</p>
      </div>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
    </div>

    <el-alert v-if="loaded && me.status !== 'APPROVED'" type="warning" show-icon :closable="false" class="notice"
              title="账号未通过审核，商品与看板功能暂不可用"
              description="请等待管理员完成资质审核；审核通过后即可管理商品并查看业主需求趋势。" />

    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-label">资质状态</div>
        <div class="stat-value">
          <el-tag :type="statusType(me.status)" effect="dark">{{ statusLabel(me.status) }}</el-tag>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-label">主营品类</div>
        <div class="stat-value text">{{ me.category || '-' }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">入驻时间</div>
        <div class="stat-value text">{{ me.createTime || '-' }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">商品数量</div>
        <div class="stat-value">{{ productCount }}</div>
      </div>
    </div>

    <div class="two-col">
      <div class="page-card">
        <h3 class="card-title">企业资质信息</h3>
        <el-descriptions :column="1" border size="small" v-loading="loading">
          <el-descriptions-item label="企业名称">{{ me.name || '-' }}</el-descriptions-item>
          <el-descriptions-item label="统一社会信用代码">{{ me.creditCode || '-' }}</el-descriptions-item>
          <el-descriptions-item label="主营品类">{{ me.category || '-' }}</el-descriptions-item>
          <el-descriptions-item label="联系人">{{ me.contactName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="联系电话">{{ me.contactPhone || '-' }}</el-descriptions-item>
          <el-descriptions-item label="联系邮箱">{{ me.contactEmail || '-' }}</el-descriptions-item>
          <el-descriptions-item label="企业简介">{{ me.intro || '-' }}</el-descriptions-item>
          <el-descriptions-item label="驳回原因">
            <span v-if="me.auditReason" class="err">{{ me.auditReason }}</span>
            <span v-else>-</span>
          </el-descriptions-item>
        </el-descriptions>
      </div>

      <div class="page-card">
        <div class="card-head">
          <h3 class="card-title">审核留痕</h3>
          <el-button text :icon="Refresh" @click="loadLogs">刷新</el-button>
        </div>
        <el-empty v-if="!logs.length" description="暂无审核记录" :image-size="70" />
        <el-timeline v-else>
          <el-timeline-item v-for="log in logs" :key="log.id" :timestamp="log.createTime" placement="top"
                            :type="statusType(log.toStatus)">
            <div class="log-item">
              <div class="log-title">{{ actionLabel(log.action) }}</div>
              <div class="log-sub">状态：{{ statusLabel(log.fromStatus) }} → {{ statusLabel(log.toStatus) }}</div>
              <div v-if="log.reason" class="log-reason">原因：{{ log.reason }}</div>
              <div v-if="log.operatorId" class="log-sub">操作人 ID：{{ log.operatorId }}</div>
            </div>
          </el-timeline-item>
        </el-timeline>
      </div>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { merchantAuditLogs, merchantMe, merchantProducts } from '@/api'

const STATUS_MAP = {
  PENDING: { label: '待审核', type: 'warning' },
  APPROVED: { label: '已通过', type: 'success' },
  REJECTED: { label: '已驳回', type: 'danger' },
  DISABLED: { label: '已停用', type: 'info' }
}
const ACTION_MAP = {
  APPLY: '提交入驻申请',
  APPROVE: '审核通过',
  REJECT: '审核驳回',
  DISABLE: '停用账号',
  ENABLE: '启用账号',
  CREATE_ACCOUNT: '创建商家账号',
  SUBMIT: '提交审核'
}

const me = ref({})
const logs = ref([])
const productCount = ref(0)
const loading = ref(false)
const loaded = ref(false)

function statusLabel(status) {
  return STATUS_MAP[status]?.label || status || '-'
}

function statusType(status) {
  return STATUS_MAP[status]?.type || 'info'
}

function actionLabel(action) {
  return ACTION_MAP[action] || action || '状态变更'
}

onMounted(load)

async function load() {
  loading.value = true
  try {
    me.value = (await merchantMe()) || {}
  } catch (e) {
    me.value = {}
  } finally {
    loading.value = false
    loaded.value = true
  }
  await Promise.all([loadProducts(), loadLogs()])
}

async function loadProducts() {
  try {
    const list = await merchantProducts()
    productCount.value = Array.isArray(list) ? list.length : 0
  } catch (e) {
    productCount.value = 0
  }
}

async function loadLogs() {
  try {
    const list = await merchantAuditLogs()
    logs.value = Array.isArray(list) ? list : []
  } catch (e) {
    logs.value = []
  }
}
</script>

<style scoped>
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: 14px;
}

.notice {
  margin-bottom: 14px;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}

.stat-card {
  background: #fff;
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  padding: 16px;
}

.stat-label {
  font-size: 12px;
  color: var(--ink-3);
  margin-bottom: 8px;
}

.stat-value {
  font-size: 22px;
  font-weight: 700;
  line-height: 1.3;
}

.stat-value.text {
  font-size: 15px;
  font-weight: 600;
  word-break: break-all;
}

.two-col {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.card-title {
  margin: 0 0 14px;
  font-size: 14.5px;
  font-weight: 600;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.err {
  color: #e03131;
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

@media (max-width: 1000px) {
  .two-col {
    grid-template-columns: 1fr;
  }
}
</style>
