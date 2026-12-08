<template>
  <div class="page-card">
    <el-alert class="notice" type="warning" :closable="false" show-icon
              title="采集说明：本功能仅用于毕业设计学习研究，禁止商用；已内置 robots.txt 校验、单域名限速与页数上限，采集结果只进入临时资源池，必须人工审核后才可入库。" />

    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索任务名称" clearable style="width: 200px"
                :prefix-icon="Search" @keyup.enter="load" @clear="load" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px" @change="load">
        <el-option label="待运行" value="CREATED" />
        <el-option label="运行中" value="RUNNING" />
        <el-option label="已完成" value="FINISHED" />
        <el-option label="已停止" value="STOPPED" />
        <el-option label="失败" value="FAILED" />
      </el-select>
      <el-button type="primary" :icon="MagicStick" @click="smartVisible = true">AI 智能爬虫</el-button>
      <el-button :icon="Plus" @click="createVisible = true">新建任务</el-button>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <el-button :icon="Stamp" @click="router.push('/admin/review')">去审核采集内容</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="64" />
      <el-table-column label="任务" min-width="220">
        <template #default="{ row }">
          <div class="task-name">
            {{ row.taskName }}
            <el-tag v-if="row.taskType === 'SMART'" size="small" type="warning" effect="plain">AI</el-tag>
          </div>
          <div class="task-url">{{ row.seedUrl }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="category" label="分类" width="84" />
      <el-table-column label="存储子目录" width="150">
        <template #default="{ row }">
          <span class="mono">{{ row.storageDir || '默认（按日期）' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="进度" width="170">
        <template #default="{ row }">
          <span class="progress">{{ row.fetchedCount }} 抓取 / {{ row.savedCount }} 入池</span>
          <span v-if="row.failCount" class="fail">失败 {{ row.failCount }}</span>
          <span v-if="row.skippedCount" class="skip">跳过 {{ row.skippedCount }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="106">
        <template #default="{ row }">
          <el-tag size="small" :type="statusType(row.status)">{{ row.statusText }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="当前地址" min-width="200">
        <template #default="{ row }">
          <span v-if="row.status === 'RUNNING' && row.currentUrl" class="mono current">
            {{ row.currentUrl }}
          </span>
          <span v-else class="mono muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="290" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status !== 'RUNNING'" size="small" type="primary" link @click="start(row)">
            启动
          </el-button>
          <el-button v-if="row.status === 'RUNNING'" size="small" type="warning" link @click="stop(row)">
            停止
          </el-button>
          <el-button size="small" link :icon="Tickets" @click="openDetail(row)">明细</el-button>
          <el-button size="small" link @click="viewResources(row)">资源</el-button>
          <el-dropdown trigger="click" @command="(c) => onCommand(c, row)">
            <el-button size="small" link :icon="MoreFilled">更多</el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="resume" :disabled="row.status === 'RUNNING'">
                  断点续爬 / 重试失败页
                </el-dropdown-item>
                <el-dropdown-item command="storage">设置存储子目录</el-dropdown-item>
                <el-dropdown-item command="delete" divided>删除任务</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination class="pager" background layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.current" v-model:page-size="query.size" @change="load" />

    <!-- 逐页明细：回答"爬了哪些、为什么跳过、文件落在哪" -->
    <el-drawer v-model="detailVisible" size="min(980px, 96vw)" :title="`任务明细 · ${currentTask?.taskName || ''}`">
      <div v-loading="detailLoading" class="detail">
        <div class="summary">
          <div class="sum-item saved">
            <span class="sum-num">{{ summary.SAVED || 0 }}</span><span class="sum-label">已入池</span>
          </div>
          <div class="sum-item dup">
            <span class="sum-num">{{ summary.DUPLICATE || 0 }}</span><span class="sum-label">内容重复</span>
          </div>
          <div class="sum-item short">
            <span class="sum-num">{{ summary.TOO_SHORT || 0 }}</span><span class="sum-label">正文过短</span>
          </div>
          <div class="sum-item deny">
            <span class="sum-num">{{ summary.ROBOTS_DENY || 0 }}</span><span class="sum-label">robots 禁止</span>
          </div>
          <div class="sum-item error">
            <span class="sum-num">{{ (summary.HTTP_ERROR || 0) + (summary.PARSE_ERROR || 0) }}</span>
            <span class="sum-label">失败</span>
          </div>
          <div class="sum-item total">
            <span class="sum-num">{{ summary.TOTAL || 0 }}</span><span class="sum-label">页面合计</span>
          </div>
        </div>

        <div class="storage-line">
          <el-icon><FolderOpened /></el-icon>
          <span>存储根目录：</span><code>{{ summary.storageRoot || '—' }}</code>
          <span class="sep">/</span>
          <code>{{ summary.taskStorageDir || '按日期默认目录' }}</code>
        </div>

        <div class="detail-toolbar">
          <el-radio-group v-model="pageQuery.result" size="small" @change="loadPages">
            <el-radio-button label="">全部</el-radio-button>
            <el-radio-button label="SAVED">已入池</el-radio-button>
            <el-radio-button label="TOO_SHORT">过短</el-radio-button>
            <el-radio-button label="DUPLICATE">重复</el-radio-button>
            <el-radio-button label="ROBOTS_DENY">robots</el-radio-button>
            <el-radio-button label="HTTP_ERROR">失败</el-radio-button>
          </el-radio-group>
          <div class="spacer"></div>
          <el-button size="small" :icon="Refresh" @click="loadPages">刷新明细</el-button>
        </div>

        <el-table :data="pages" size="small" border height="calc(100vh - 380px)">
          <el-table-column prop="depth" label="层" width="52" />
          <el-table-column label="地址 / 标题" min-width="300">
            <template #default="{ row }">
              <div class="page-url">{{ row.url }}</div>
              <div v-if="row.title" class="page-title">{{ row.title }}</div>
            </template>
          </el-table-column>
          <el-table-column label="结果" width="94">
            <template #default="{ row }">
              <el-tag size="small" :type="resultType(row.result)">{{ row.resultText }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="reason" label="原因" min-width="220" show-overflow-tooltip />
          <el-table-column label="字数" width="72">
            <template #default="{ row }">{{ row.charCount ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="落地文件" min-width="180">
            <template #default="{ row }">
              <span v-if="row.filePath" class="mono file">{{ row.filePath }}</span>
              <span v-else class="mono muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="大小" width="82">
            <template #default="{ row }">{{ row.fileSize ? formatSize(row.fileSize) : '—' }}</template>
          </el-table-column>
          <el-table-column label="耗时" width="78">
            <template #default="{ row }">{{ row.durationMs != null ? row.durationMs + 'ms' : '—' }}</template>
          </el-table-column>
        </el-table>

        <el-pagination class="pager" background layout="total, prev, pager, next" :total="pageTotal"
                       v-model:current-page="pageQuery.current" :page-size="pageQuery.size"
                       @current-change="loadPages" />
      </div>
    </el-drawer>

    <!-- AI 智能爬虫：只描述目标，AI 自动搜索 + 评估 + 抓取 -->
    <el-dialog v-model="smartVisible" title="AI 智能爬虫" width="540px" @closed="smartForm.goal = ''">
      <el-alert type="info" show-icon :closable="false" class="smart-tip"
                title="流程：AI 把目标翻译成搜索词 → 联网搜索 → 逐页抓取并由 AI 打相关度分 → 达标（≥6/10）内容进入临时池等待人工审核。无需提供网址。" />
      <el-form label-width="110px">
        <el-form-item label="采集目标" required>
          <el-input v-model="smartForm.goal" type="textarea" :rows="3" maxlength="200" show-word-limit
                    placeholder="用一句话描述想要的内容，例如：找 GB 50210 建筑装饰装修工程质量验收标准的全文" />
        </el-form-item>
        <el-form-item label="候选页上限">
          <el-input-number v-model="smartForm.maxPages" :min="1" :max="10" />
          <span class="smart-hint">每个候选页会实际抓取并做一次 AI 评估</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="smartVisible = false">取消</el-button>
        <el-button type="primary" :loading="smartSubmitting" :disabled="!smartForm.goal.trim()" @click="submitSmart">
          启动智能爬取
        </el-button>
      </template>
    </el-dialog>

    <!-- 新建任务 -->
    <el-dialog v-model="createVisible" title="新建采集任务" width="560px" @closed="resetForm">
      <el-form :model="form" label-width="110px">
        <el-form-item label="任务名称" required>
          <el-input v-model="form.taskName" placeholder="如：住宅装饰装修工程施工规范采集" />
        </el-form-item>
        <el-form-item label="种子地址" required>
          <el-input v-model="form.seedUrl" placeholder="https://example.com/standard/index.html" />
        </el-form-item>
        <el-form-item label="限定域名">
          <el-input v-model="form.allowDomain" placeholder="为空则使用种子地址的域名" />
        </el-form-item>
        <el-form-item label="URL 关键词">
          <el-input v-model="form.urlPattern" placeholder="只跟进包含该关键词的链接，如：规范" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.category" placeholder="请选择" style="width: 100%">
            <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="存储子目录">
          <el-input v-model="form.storageDir" placeholder="相对路径，如 crawl/gb-standards，留空按日期存放" />
        </el-form-item>
        <el-form-item label="最大页数">
          <el-input-number v-model="form.maxPages" :min="1" :max="50" />
          <span class="form-tip">单次运行上限 50 页，防止任务失控</span>
        </el-form-item>
        <el-form-item label="请求间隔">
          <el-input-number v-model="form.rateLimitMs" :min="1000" :max="20000" :step="500" />
          <span class="form-tip">毫秒，最小 1000ms（服务端会强制校验）</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submit">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  FolderOpened,
  MagicStick,
  MoreFilled,
  Plus,
  Refresh,
  Search,
  Stamp,
  Tickets
} from '@element-plus/icons-vue'
import {
  createTask,
  deleteTask,
  pageTasks,
  resumeTask,
  smartCrawl,
  startTask,
  stopTask,
  taskPages,
  taskSummary,
  updateTaskStorageDir
} from '@/api'

/**
 * 爬虫控制台。
 *
 * 相比"只看进度条"的普通采集管理，这里补上了三件可观测性的事：
 * 一是每个 URL 的结果与原因（crawl_page），二是落地文件的确切路径与大小，
 * 三是断点续爬 —— 已成功的页面不重复请求，失败页在重跑时自然被重试。
 */
const router = useRouter()
const categories = ['综合', '水电', '泥瓦', '木工', '油漆', '防水', '验收', '材料', '安全']

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ current: 1, size: 10, keyword: '', status: '' })

const createVisible = ref(false)
const creating = ref(false)
/** V2.5：AI 智能爬虫 */
const smartVisible = ref(false)
const smartSubmitting = ref(false)
const smartForm = reactive({ goal: '', maxPages: 6 })

async function submitSmart() {
  smartSubmitting.value = true
  try {
    await smartCrawl({ goal: smartForm.goal.trim(), maxPages: smartForm.maxPages })
    smartVisible.value = false
    ElMessage.success('智能爬取任务已启动，AI 正在搜索与评估，稍后刷新查看进度')
    query.current = 1
    await load()
  } finally {
    smartSubmitting.value = false
  }
}const form = reactive({
  taskName: '',
  seedUrl: '',
  allowDomain: '',
  urlPattern: '',
  category: '综合',
  storageDir: '',
  maxPages: 20,
  rateLimitMs: 2500
})

const detailVisible = ref(false)
const detailLoading = ref(false)
const currentTask = ref(null)
const summary = ref({})
const pages = ref([])
const pageTotal = ref(0)
const pageQuery = reactive({ current: 1, size: 20, result: '' })
onMounted(load)

async function load() {
  loading.value = true
  try {
    const data = await pageTasks(query)
    rows.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

function statusType(status) {
  return {
    CREATED: 'info',
    RUNNING: 'warning',
    FINISHED: 'success',
    STOPPED: 'info',
    FAILED: 'danger'
  }[status] || 'info'
}

function resultType(result) {
  return {
    SAVED: 'success',
    DUPLICATE: 'info',
    TOO_SHORT: 'warning',
    ROBOTS_DENY: 'warning',
    HTTP_ERROR: 'danger',
    PARSE_ERROR: 'danger'
  }[result] || 'info'
}

async function submit() {
  if (!form.taskName || !form.seedUrl) {
    ElMessage.warning('请填写任务名称与种子地址')
    return
  }
  creating.value = true
  try {
    await createTask({ ...form })
    ElMessage.success('任务创建成功')
    createVisible.value = false
    resetForm()
    load()
  } finally {
    creating.value = false
  }
}

function resetForm() {
  Object.assign(form, {
    taskName: '', seedUrl: '', allowDomain: '', urlPattern: '', category: '综合',
    storageDir: '', maxPages: 20, rateLimitMs: 2500
  })
}

async function start(row) {
  await startTask(row.id)
  ElMessage.success('任务已启动，采集在后台进行')
  setTimeout(load, 800)
}

async function stop(row) {
  await stopTask(row.id)
  ElMessage.success('已发送停止指令')
  load()
}

async function startResume(row) {
  const retryable = await resumeTask(row.id)
  ElMessage.success(retryable > 0
    ? `已续爬，本次将重试 ${retryable} 个未成功页面`
    : '已续爬，已成功的页面会被跳过')
  setTimeout(load, 800)
}

async function onCommand(command, row) {
  if (command === 'resume') {
    await startResume(row)
  } else if (command === 'storage') {
    await editStorage(row)
  } else if (command === 'delete') {
    await remove(row)
  }
}

async function editStorage(row) {
  try {
    const { value } = await ElMessageBox.prompt(
      '填写相对存储根目录的子目录，例如 crawl/gb-standards；留空表示按日期存放。修改只影响后续写入的文件。',
      '设置存储子目录',
      { inputValue: row.storageDir || '', confirmButtonText: '保存', cancelButtonText: '取消' }
    )
    await updateTaskStorageDir(row.id, { storageDir: value || null })
    ElMessage.success('已保存，新抓取的文件会写入该目录')
    load()
  } catch (e) {
    if (e !== 'cancel') ElMessage.warning(e.message || '保存失败')
  }
}

async function remove(row) {
  await ElMessageBox.confirm(`确定删除任务「${row.taskName}」？（已审核通过的资源会保留用于追溯）`, '删除任务',
    { type: 'warning' })
  await deleteTask(row.id)
  ElMessage.success('已删除')
  load()
}

function viewResources(row) {
  router.push({ path: '/admin/review', query: { taskId: row.id, status: 'PENDING' } })
}

async function openDetail(row) {
  currentTask.value = row
  detailVisible.value = true
  pageQuery.current = 1
  pageQuery.result = ''
  await Promise.all([loadSummary(row.id), loadPages()])
}

async function loadSummary(taskId) {
  try {
    summary.value = await taskSummary(taskId || currentTask.value.id)
  } catch (e) {
    summary.value = {}
  }
}

async function loadPages() {
  if (!currentTask.value) return
  detailLoading.value = true
  try {
    const params = { current: pageQuery.current, size: pageQuery.size }
    if (pageQuery.result) params.result = pageQuery.result
    const data = await taskPages(currentTask.value.id, params)
    pages.value = data.records || []
    pageTotal.value = data.total || 0
  } finally {
    detailLoading.value = false
  }
}

function formatSize(bytes) {
  if (!bytes) return '—'
  if (bytes < 1024) return bytes + 'B'
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + 'KB'
  return (bytes / 1024 / 1024).toFixed(1) + 'MB'
}
</script>

<style scoped>
.notice {
  margin-bottom: 14px;
}

.task-name {
  font-weight: 600;
  font-size: 13.5px;
  display: flex;
  align-items: center;
  gap: 6px;
}

.smart-tip {
  margin-bottom: 14px;
}

.smart-hint {
  margin-left: 10px;
  font-size: 12px;
  color: var(--ink-3);
}

.task-url {
  font-size: 11.5px;
  color: var(--ink-3);
  word-break: break-all;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11.5px;
  word-break: break-all;
}

.mono.muted {
  color: var(--ink-3);
}

.mono.current {
  color: var(--brand-dark);
}

.progress {
  font-size: 12.5px;
}

.fail {
  display: block;
  font-size: 11.5px;
  color: #e03131;
}

.skip {
  display: block;
  font-size: 11.5px;
  color: #ad6800;
}

.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

.form-tip {
  margin-left: 10px;
  font-size: 12px;
  color: var(--ink-3);
}

.detail {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.summary {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
}

.sum-item {
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 10px 12px;
  background: #fff;
}

.sum-num {
  display: block;
  font-size: 19px;
  font-weight: 700;
  color: var(--ink);
}

.sum-label {
  font-size: 11.5px;
  color: var(--ink-3);
}

.sum-item.saved .sum-num {
  color: #2f9e44;
}

.sum-item.error .sum-num {
  color: #e03131;
}

.sum-item.short .sum-num,
.sum-item.deny .sum-num {
  color: #ad6800;
}

.storage-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 12.5px;
  color: var(--ink-2);
  background: #faf9f7;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 8px 12px;
}

.storage-line code {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11.5px;
  color: var(--brand-dark);
}

.storage-line .sep {
  color: var(--ink-3);
}

.detail-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
}

.page-url {
  font-size: 12px;
  word-break: break-all;
}

.page-title {
  font-size: 11.5px;
  color: var(--ink-3);
  margin-top: 2px;
}

.file {
  color: var(--ink-2);
}

@media (max-width: 900px) {
  .summary {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
</style>
