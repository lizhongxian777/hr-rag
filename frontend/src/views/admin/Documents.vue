<template>
  <div class="page-card">
    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索标题 / 标准号" clearable style="width: 220px"
                :prefix-icon="Search" @keyup.enter="load" @clear="load" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 150px" @change="load">
        <el-option v-for="(label, key) in statusMap" :key="key" :label="label" :value="key" />
      </el-select>
      <el-select v-model="query.sourceType" placeholder="全部来源" clearable style="width: 130px" @change="load">
        <el-option label="人工上传" value="UPLOAD" />
        <el-option label="爬虫采集" value="CRAWL" />
      </el-select>
      <el-button type="primary" :icon="Upload" @click="uploadVisible = true">上传文档</el-button>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <el-button :icon="Coin" @click="openVector">向量库状态</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="文档" min-width="240">
        <template #default="{ row }">
          <div class="doc-title">{{ row.title }}</div>
          <div class="doc-sub">
            <el-tag v-if="row.docNo" size="small" effect="plain">{{ row.docNo }}</el-tag>
            <span v-if="row.category">{{ row.category }}</span>
            <span v-if="hasActiveError(row)" class="err">{{ row.errorMsg }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="来源" width="110">
        <template #default="{ row }">
          <el-tag size="small" :type="row.sourceType === 'CRAWL' ? 'warning' : 'info'" effect="plain">
            {{ row.sourceType === 'CRAWL' ? '爬虫采集' : '人工上传' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="120">
        <template #default="{ row }">
          <el-tag size="small" :type="hasActiveError(row) ? 'danger' : statusType(row.status)"
                  :title="row.lastSuccessAt ? '最近成功：' + row.lastSuccessAt : ''">
            {{ hasActiveError(row) ? '入库异常' : row.statusText }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="chunkCount" label="切片" width="80" />
      <el-table-column prop="uploaderName" label="提交人" width="110" />
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column label="操作" width="360" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status === 'PENDING_REVIEW'" size="small" type="primary" link @click="openReview(row)">
            审核
          </el-button>
          <el-button v-if="['PARSED', 'INDEXED'].includes(row.status)" size="small" type="success" link
                     @click="doIndex(row)">向量化入库</el-button>
          <el-button v-if="['PARSED', 'INDEXED'].includes(row.status)" size="small" link @click="openChunks(row)">
            切片管理
          </el-button>
          <el-button v-if="['PARSED', 'INDEXED', 'REJECTED'].includes(row.status)" size="small" link
                     @click="doReparse(row)">重新解析</el-button>
          <el-button size="small" link @click="openVerify(row)">核对入库</el-button>
          <el-button v-if="row.status !== 'DISCARDED'" size="small" type="warning" link @click="doDiscard(row)">
            废弃
          </el-button>
          <el-button size="small" type="danger" link @click="doDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination class="pager" background layout="total, sizes, prev, pager, next" :total="total"
                   v-model:current-page="query.current" v-model:page-size="query.size"
                   :page-sizes="[10, 20, 50]" @change="load" />

    <!-- 上传 -->
    <el-dialog v-model="uploadVisible" title="上传家装规范文档" width="520px" @closed="resetUpload">
      <el-alert type="info" :closable="false" show-icon
                title="上传后进入「待审核」，管理员审核通过才会解析；解析完成还需手动「向量化入库」。" />
      <el-form :model="uploadForm" label-width="80px" class="mt">
        <el-form-item label="文件">
          <el-upload drag :auto-upload="false" :limit="1" :on-change="onFileChange" :on-remove="() => (uploadFile = null)"
                     accept=".pdf,.docx,.txt,.md,.html">
            <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
            <div class="el-upload__text">拖拽文件到此处，或<em>点击选择</em></div>
            <template #tip>
              <div class="el-upload__tip">支持 PDF / DOCX / TXT / MD / HTML，单个不超过 100MB</div>
            </template>
          </el-upload>
        </el-form-item>
        <el-form-item label="标题">
          <el-input v-model="uploadForm.title" placeholder="如：住宅装饰装修工程施工规范" />
        </el-form-item>
        <el-form-item label="标准号">
          <el-input v-model="uploadForm.docNo" placeholder="如：GB 50327-2001" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="uploadForm.category" placeholder="请选择" style="width: 100%">
            <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadVisible = false">取消</el-button>
        <el-button type="primary" :loading="uploading" @click="submitUpload">上传</el-button>
      </template>
    </el-dialog>

    <!-- 审核 -->
    <el-dialog v-model="reviewVisible" title="文档审核" width="480px">
      <p class="dialog-tip">《{{ current?.title }}》</p>
      <el-radio-group v-model="reviewForm.pass">
        <el-radio :value="true">通过，进入解析流程</el-radio>
        <el-radio :value="false">驳回</el-radio>
      </el-radio-group>
      <el-input v-model="reviewForm.remark" type="textarea" :rows="3" class="mt"
                placeholder="审核意见（驳回时必填，说明原因）" />
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button type="primary" @click="submitReview">提交</el-button>
      </template>
    </el-dialog>

    <!-- 切片管理 -->
    <el-drawer v-model="chunkVisible" size="62%" :title="`切片管理 · ${current?.title || ''}`">
      <div class="chunk-toolbar">
        <span class="chunk-tip">共 {{ chunks.length }} 个切片。编辑后将自动重建该切片的向量。</span>
        <el-button size="small" :icon="Refresh" @click="loadChunks">刷新</el-button>
      </div>
      <el-empty v-if="!chunks.length" description="暂无切片，请先审核通过并完成解析" />
      <div v-for="c in chunks" :key="c.id" class="chunk-item">
        <div class="chunk-head">
          <span class="chunk-no">#{{ c.chunkIndex + 1 }}</span>
          <span class="chunk-len">{{ c.charCount }} 字</span>
          <el-tag size="small" :type="c.embeddingStatus === 1 ? 'success' : 'info'" effect="plain">
            {{ c.embeddingStatus === 1 ? '已向量化' : '未向量化' }}
          </el-tag>
          <div class="spacer"></div>
          <el-switch v-model="c.enabled" :active-value="1" :inactive-value="0" size="small"
                     active-text="启用" @change="(v) => toggleChunk(c, v)" />
          <el-button size="small" type="danger" link @click="removeChunk(c)">删除</el-button>
        </div>
        <el-input v-model="c.content" type="textarea" :rows="4" />
        <div class="chunk-actions">
          <el-button size="small" type="primary" plain @click="saveChunk(c)">保存并重建向量</el-button>
        </div>
      </div>
    </el-drawer>

    <!-- 向量库状态 -->
    <el-dialog v-model="vectorVisible" title="向量库运行状态" width="560px">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="Qdrant 可用">{{ vector.qdrantAvailable ? '是' : '否' }}</el-descriptions-item>
        <el-descriptions-item label="地址">{{ vector.qdrantAddress }}</el-descriptions-item>
        <el-descriptions-item label="Collection">{{ vector.collection }}</el-descriptions-item>
        <el-descriptions-item label="向量数量">{{ vector.points }}</el-descriptions-item>
        <el-descriptions-item label="BM25 索引">{{ JSON.stringify(vector.bm25 || {}) }}</el-descriptions-item>
      </el-descriptions>
      <el-alert class="mt" type="warning" :closable="false" show-icon
                title="重建会重新向量化所有已解析文档，耗时较长，建议在低峰期执行。" />
      <template #footer>
        <el-button @click="vectorVisible = false">关闭</el-button>
        <el-button type="primary" :loading="rebuilding" @click="doRebuild">重建全部向量</el-button>
      </template>
    </el-dialog>

    <!-- 单篇文档入库核对 -->
    <el-dialog v-model="verifyVisible" title="真实入库核对" width="560px">
      <el-alert :type="verifyResult.consistent ? 'success' : 'error'" :closable="false" show-icon
                :title="verifyResult.consistent ? '三层计数一致，该文档确实已入库' : '存在不一致，请勿仅凭状态标签判断'" />
      <el-descriptions class="mt" :column="2" border size="small">
        <el-descriptions-item label="文档状态">{{ verifyResult.status }}</el-descriptions-item>
        <el-descriptions-item label="chunk_count">{{ verifyResult.chunkCount }}</el-descriptions-item>
        <el-descriptions-item label="启用切片">{{ verifyResult.enabledChunks }}</el-descriptions-item>
        <el-descriptions-item label="已向量化切片">{{ verifyResult.embeddedChunks }}</el-descriptions-item>
        <el-descriptions-item label="有 pointId 切片">{{ verifyResult.chunksWithPoint }}</el-descriptions-item>
        <el-descriptions-item label="Qdrant 该文档点数">{{ verifyResult.qdrantPoints }}</el-descriptions-item>
        <el-descriptions-item label="关系库状态层">{{ verifyResult.documentLayerOk ? '通过' : '不通过' }}</el-descriptions-item>
        <el-descriptions-item label="切片层">{{ verifyResult.chunkLayerOk ? '通过' : '不通过' }}</el-descriptions-item>
        <el-descriptions-item label="向量库层">{{ verifyResult.vectorLayerOk ? '通过' : '不通过' }}</el-descriptions-item>
        <el-descriptions-item label="最近成功">{{ verifyResult.lastSuccessAt || '-' }}</el-descriptions-item>
      </el-descriptions>
      <p v-if="verifyResult.errorMsg" class="err mt">当前错误：{{ verifyResult.errorMsg }}</p>
      <p class="hint mt">{{ verifyResult.hint }}</p>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Coin, Refresh, Search, Upload, UploadFilled } from '@element-plus/icons-vue'
import {
  deleteChunk, deleteDocument, discardDocument, getChunks, getDocument, indexDocument, pageDocuments,
  rebuildVectors, reparseDocument, reviewDocument, updateChunk, updateChunkEnabled,
  uploadDocument, vectorStatus, verifyDocument
} from '@/api'

const statusMap = {
  PENDING_REVIEW: '待审核',
  PARSING: '解析中',
  PARSED: '已切片待入库',
  INDEXED: '已入库',
  REJECTED: '审核驳回',
  DISCARDED: '已废弃'
}

const categories = ['综合', '水电', '泥瓦', '木工', '油漆', '防水', '验收', '材料', '安全']

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ current: 1, size: 10, keyword: '', status: '', sourceType: '' })

const uploadVisible = ref(false)
const uploading = ref(false)
const uploadFile = ref(null)
const uploadForm = reactive({ title: '', docNo: '', category: '' })

const reviewVisible = ref(false)
const reviewForm = reactive({ pass: true, remark: '' })

const chunkVisible = ref(false)
const chunks = ref([])

const vectorVisible = ref(false)
const vector = ref({})
const rebuilding = ref(false)

const verifyVisible = ref(false)
const verifyResult = ref({})

const current = ref(null)

onMounted(load)

async function load() {
  loading.value = true
  try {
    const data = await pageDocuments(query)
    rows.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function statusType(status) {
  return {
    PENDING_REVIEW: 'warning',
    PARSING: 'info',
    PARSED: '',
    INDEXED: 'success',
    REJECTED: 'danger',
    DISCARDED: 'info'
  }[status] || 'info'
}

/** 只有"错误时间晚于最近成功时间"才算当前错误；后端成功时也会直接清空 errorMsg */
function hasActiveError(row) {
  if (!row?.errorMsg) return false
  if (!row.lastSuccessAt) return true
  if (!row.errorAt) return true
  return String(row.errorAt) > String(row.lastSuccessAt)
}

/**
 * 异步任务提交后轮询真实结果：以 lastSuccessAt / errorAt 变化作为完成凭据。
 * 旧实现固定 1.5 秒刷新一次，把"已提交"当成"已成功"，任务失败也照样提示成功。
 */
async function waitTask(row, kind) {
  const before = await getDocument(row.id)
  const baseSuccess = before.lastSuccessAt || ''
  const baseError = before.errorAt || ''
  await (kind === 'index' ? indexDocument(row.id) : reparseDocument(row.id))
  const deadline = Date.now() + 90000
  while (Date.now() < deadline) {
    await new Promise((r) => setTimeout(r, 1200))
    let cur
    try {
      cur = await getDocument(row.id)
    } catch (e) {
      break
    }
    if ((cur.lastSuccessAt || '') !== baseSuccess || (cur.errorAt || '') !== baseError) {
      await load()
      if (hasActiveError(cur)) {
        ElMessage.error('任务执行失败：' + cur.errorMsg)
      } else {
        ElMessage.success(kind === 'index' ? '向量化入库成功，状态已刷新' : '重新解析成功，状态已刷新')
      }
      return
    }
  }
  await load()
  ElMessage.warning('任务仍在执行，请稍后点击刷新查看结果')
}

/* ---------------- 上传 ---------------- */
function onFileChange(file) {
  uploadFile.value = file.raw
  if (!uploadForm.title) {
    uploadForm.title = file.name.replace(/\.[^.]+$/, '')
  }
}

function resetUpload() {
  uploadFile.value = null
  uploadForm.title = ''
  uploadForm.docNo = ''
  uploadForm.category = ''
}

async function submitUpload() {
  if (!uploadFile.value) {
    ElMessage.warning('请选择文件')
    return
  }
  const fd = new FormData()
  fd.append('file', uploadFile.value)
  fd.append('title', uploadForm.title || '')
  fd.append('docNo', uploadForm.docNo || '')
  fd.append('category', uploadForm.category || '')
  uploading.value = true
  try {
    await uploadDocument(fd)
    ElMessage.success('上传成功，等待审核')
    uploadVisible.value = false
    resetUpload()
    load()
  } finally {
    uploading.value = false
  }
}

/* ---------------- 审核 ---------------- */
function openReview(row) {
  current.value = row
  reviewForm.pass = true
  reviewForm.remark = ''
  reviewVisible.value = true
}

async function submitReview() {
  if (!reviewForm.pass && !reviewForm.remark.trim()) {
    ElMessage.warning('驳回时请填写审核意见')
    return
  }
  await reviewDocument(current.value.id, { ...reviewForm })
  ElMessage.success(reviewForm.pass ? '审核通过，正在后台解析' : '已驳回')
  reviewVisible.value = false
  load()
}

/* ---------------- 其他操作 ---------------- */
async function doIndex(row) {
  await ElMessageBox.confirm(`确认将《${row.title}》的切片写入向量库？`, '向量化入库', { type: 'info' })
  await waitTask(row, 'index')
}

async function doReparse(row) {
  await waitTask(row, 'reparse')
}

async function openVerify(row) {
  verifyResult.value = await verifyDocument(row.id)
  verifyVisible.value = true
}

async function doDiscard(row) {
  await ElMessageBox.confirm(`废弃后《${row.title}》将立即移出检索范围，确认？`, '废弃文档', { type: 'warning' })
  await discardDocument(row.id)
  ElMessage.success('已废弃')
  load()
}

async function doDelete(row) {
  await ElMessageBox.confirm(`将彻底删除《${row.title}》及其全部切片与向量，不可恢复！`, '删除文档', {
    type: 'error',
    confirmButtonText: '确认删除'
  })
  await deleteDocument(row.id)
  ElMessage.success('已删除')
  load()
}

/* ---------------- 切片 ---------------- */
async function openChunks(row) {
  current.value = row
  chunkVisible.value = true
  await loadChunks()
}

async function loadChunks() {
  chunks.value = await getChunks(current.value.id)
}

async function saveChunk(chunk) {
  await updateChunk(chunk.id, { content: chunk.content, enabled: chunk.enabled })
  ElMessage.success('已保存并重建向量')
  loadChunks()
}

async function toggleChunk(chunk, value) {
  await updateChunkEnabled(chunk.id, value)
  ElMessage.success(value === 1 ? '已启用并重建向量' : '已禁用并移出检索')
}

async function removeChunk(chunk) {
  await ElMessageBox.confirm('删除该切片将从向量库中一并移除，确认？', '删除切片', { type: 'warning' })
  await deleteChunk(chunk.id)
  ElMessage.success('已删除')
  loadChunks()
  load()
}

/* ---------------- 向量库 ---------------- */
async function openVector() {
  vector.value = await vectorStatus()
  vectorVisible.value = true
}

async function doRebuild() {
  rebuilding.value = true
  try {
    vector.value = await rebuildVectors()
    ElMessage.success('重建完成')
  } finally {
    rebuilding.value = false
  }
}
</script>

<style scoped>
.doc-title {
  font-weight: 600;
  font-size: 13.5px;
}

.doc-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  margin-top: 4px;
  font-size: 12px;
  color: var(--ink-3);
}

.err {
  color: #e03131;
}

.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

.mt {
  margin-top: 14px;
}

.dialog-tip {
  margin: 0 0 12px;
  font-weight: 600;
}

.chunk-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.chunk-tip {
  font-size: 12px;
  color: var(--ink-3);
}

.chunk-item {
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 12px;
  margin-bottom: 12px;
  background: #fcfbf9;
}

.chunk-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--ink-3);
}

.chunk-no {
  font-weight: 700;
  color: var(--brand);
}

.chunk-actions {
  margin-top: 8px;
  text-align: right;
}

.spacer {
  flex: 1;
}
</style>
