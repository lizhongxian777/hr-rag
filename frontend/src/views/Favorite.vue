<template>
  <div class="fav-page">
    <header class="topbar">
      <div class="brand" @click="router.push('/')">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">我的收藏</div>
          <div class="brand-sub">随时回查规范结论与原文</div>
        </div>
      </div>
      <nav class="nav">
        <button type="button" class="nav-item" @click="router.push('/')">智能问答</button>
        <button type="button" class="nav-item" @click="router.push('/hall')">问答大厅</button>
        <button type="button" class="nav-item active">我的收藏</button>
      </nav>
      <UserMenu />
    </header>

    <main class="body">
      <div class="layout">
        <!-- 左：收藏夹 -->
        <aside class="folders">
          <div class="folders-head">
            <span>收藏夹</span>
            <el-button text :icon="Plus" size="small" @click="createFolder">新建</el-button>
          </div>
          <button type="button" :class="['folder', activeFolder === null && 'on']" @click="pickFolder(null)">
            <el-icon><Files /></el-icon>
            <span class="folder-name">全部收藏</span>
            <span class="folder-count">{{ totalCount }}</span>
          </button>
          <button v-for="f in folders" :key="f.id ?? 'none'" type="button"
                  :class="['folder', activeFolder === (f.id ?? -1) && 'on']" @click="pickFolder(f.id ?? -1)">
            <el-icon><Folder /></el-icon>
            <span class="folder-name">{{ f.name }}</span>
            <span class="folder-count">{{ f.count }}</span>
            <el-dropdown v-if="f.id && !f.isDefault" trigger="click" @command="(c) => onFolderCommand(c, f)">
              <span class="folder-more" @click.stop>···</span>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="rename">重命名</el-dropdown-item>
                  <el-dropdown-item command="delete" divided>删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </button>
        </aside>

        <!-- 右：列表 -->
        <section class="list-panel">
          <div class="toolbar">
            <div class="filters">
              <button v-for="t in types" :key="t.value" type="button"
                      :class="['chip', type === t.value && 'on']" @click="pickType(t.value)">{{ t.label }}</button>
            </div>
            <el-input v-model="keyword" class="search" placeholder="搜索标题、正文或标签" clearable
                      :prefix-icon="Search" @keyup.enter="reload" @clear="reload" />
          </div>

          <div v-loading="loading" class="cards">
            <el-empty v-if="!loading && !list.length"
                      description="还没有收藏。在问答页点击回答下方的「收藏」，或在规范条文、大厅问答上收藏。" />

            <article v-for="item in list" :key="item.id" class="card">
              <div class="card-head">
                <span class="badge">{{ item.targetTypeText }}</span>
                <span class="folder-tag">{{ item.folderName }}</span>
                <span class="time">{{ formatTime(item.createTime) }}</span>
              </div>

              <h3 class="title" @click="open(item)">{{ item.title }}</h3>
              <p class="excerpt" @click="open(item)">{{ item.excerpt }}</p>

              <div v-if="item.tags" class="tags">
                <span v-for="tag in splitTags(item.tags)" :key="tag" class="tag">{{ tag }}</span>
              </div>
              <p v-if="item.note" class="note">备注：{{ item.note }}</p>

              <div class="card-foot">
                <span v-if="!item.available" class="unavailable">原内容已删除，仅保留快照</span>
                <div class="spacer"></div>
                <el-button size="small" text :icon="ChatDotRound" :disabled="!canJump(item)" @click="jump(item)">
                  {{ item.targetType === 'HALL' ? '查看大厅' : '查看原对话' }}
                </el-button>
                <el-button size="small" text :icon="EditPen" @click="edit(item)">备注</el-button>
                <el-button size="small" text :icon="Delete" class="danger" @click="remove(item)">取消收藏</el-button>
              </div>
            </article>

            <div v-if="list.length" class="pager">
              <el-pagination background layout="prev, pager, next" :total="total" :page-size="size"
                             :current-page="current" @current-change="onPage" />
            </div>
          </div>
        </section>
      </div>
    </main>

    <!-- 详情：正文 + 引用快照 -->
    <el-dialog v-model="detailVisible" :title="detail?.title" width="min(720px, 92vw)">
      <div v-if="detail" class="detail">
        <div class="detail-meta">
          <span class="badge">{{ detail.targetTypeText }}</span>
          <span>{{ formatTime(detail.createTime) }}</span>
          <span v-if="!detail.available" class="unavailable">原内容已删除</span>
        </div>
        <div class="detail-body">{{ detail.excerpt }}</div>
        <div v-if="detail.sources && detail.sources.length" class="detail-sources">
          <h4>当时引用的依据</h4>
          <div v-for="(s, i) in detail.sources" :key="i" class="detail-source">
            <div class="ds-head">
              <span class="ds-no">[{{ s.rankNo || i + 1 }}]</span>
              <span class="ds-title">{{ s.docTitle }}</span>
              <span v-if="s.docNo" class="ds-docno">{{ s.docNo }}</span>
            </div>
            <p class="ds-snippet">{{ s.snippet }}</p>
          </div>
        </div>
      </div>
    </el-dialog>

    <!-- 编辑备注与分组 -->
    <el-dialog v-model="editVisible" title="编辑收藏" width="min(480px, 92vw)">
      <el-form label-width="72px">
        <el-form-item label="收藏夹">
          <el-select v-model="form.folderId" placeholder="未分类" clearable style="width: 100%">
            <el-option v-for="f in folders.filter((x) => x.id)" :key="f.id" :label="f.name" :value="f.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="form.tags" placeholder="逗号分隔，例如：防水,验收" maxlength="200" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.note" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="记下你为什么收藏它" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveEdit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ChatDotRound,
  Delete,
  EditPen,
  Files,
  Folder,
  Plus,
  Search
} from '@element-plus/icons-vue'
import {
  createFolder as apiCreateFolder,
  deleteFolder as apiDeleteFolder,
  myFolders,
  pageFavorites,
  renameFolder as apiRenameFolder,
  removeFavorite,
  updateFavorite
} from '@/api'
import UserMenu from '@/components/UserMenu.vue'

/**
 * 我的收藏。
 *
 * 收藏是"半快照"：原会话删掉后正文仍在（excerpt 快照），
 * 但"查看原对话"会置灰 —— 而不是点进去 404，这正是快照设计想要的效果。
 */
const router = useRouter()

const folders = ref([])
const activeFolder = ref(null)
const type = ref('')
const keyword = ref('')
const list = ref([])
const total = ref(0)
const current = ref(1)
const size = 10
const loading = ref(false)

const detail = ref(null)
const detailVisible = ref(false)

const editVisible = ref(false)
const saving = ref(false)
const editing = ref(null)
const form = ref({ folderId: null, tags: '', note: '' })

const types = [
  { label: '全部', value: '' },
  { label: '回答', value: 'MESSAGE' },
  { label: '会话', value: 'SESSION' },
  { label: '条文', value: 'CHUNK' },
  { label: '大厅', value: 'HALL' }
]

const totalCount = computed(() => folders.value.reduce((sum, f) => sum + (f.count || 0), 0))

async function loadFolders() {
  folders.value = await myFolders()
}

async function loadList() {
  loading.value = true
  try {
    const params = { current: current.value, size }
    // -1 表示"未分类"，0/null 表示不筛选
    if (activeFolder.value !== null) params.folderId = activeFolder.value
    if (type.value) params.targetType = type.value
    if (keyword.value) params.keyword = keyword.value
    const res = await pageFavorites(params)
    list.value = res.records || []
    total.value = res.total || 0
  } finally {
    loading.value = false
  }
}

function reload() {
  current.value = 1
  loadList()
}

function pickFolder(id) {
  activeFolder.value = id
  reload()
}

function pickType(value) {
  type.value = value
  reload()
}

function onPage(page) {
  current.value = page
  loadList()
}

async function createFolder() {
  try {
    const { value } = await ElMessageBox.prompt('给收藏夹起个名字，例如：防水验收要点', '新建收藏夹', {
      confirmButtonText: '创建',
      cancelButtonText: '取消',
      inputPattern: /\S+/,
      inputErrorMessage: '名称不能为空'
    })
    await apiCreateFolder({ name: value.trim() })
    await loadFolders()
    ElMessage.success('已创建')
  } catch (e) {
    if (e !== 'cancel') ElMessage.warning(e.message || '创建失败')
  }
}

async function onFolderCommand(command, folder) {
  if (command === 'rename') {
    try {
      const { value } = await ElMessageBox.prompt('新的名称', '重命名收藏夹', {
        confirmButtonText: '保存',
        cancelButtonText: '取消',
        inputValue: folder.name
      })
      await apiRenameFolder(folder.id, { name: value.trim() })
      await loadFolders()
    } catch (e) {
      if (e !== 'cancel') ElMessage.warning(e.message || '重命名失败')
    }
  } else if (command === 'delete') {
    try {
      await ElMessageBox.confirm('删除收藏夹后，夹内收藏会移动到「未分类」，不会被删除。', '删除收藏夹', {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消'
      })
      await apiDeleteFolder(folder.id)
      if (activeFolder.value === folder.id) activeFolder.value = null
      await Promise.all([loadFolders(), loadList()])
      ElMessage.success('已删除')
    } catch (e) {
      if (e !== 'cancel') ElMessage.warning(e.message || '删除失败')
    }
  }
}

function open(item) {
  detail.value = item
  detailVisible.value = true
}

function canJump(item) {
  if (!item.available) return false
  return item.targetType === 'MESSAGE' || item.targetType === 'SESSION' || item.targetType === 'HALL'
}

function jump(item) {
  if (item.targetType === 'HALL') {
    router.push('/hall')
    return
  }
  if (item.sessionId) {
    router.push({ path: '/', query: { session: item.sessionId } })
  }
}

function edit(item) {
  editing.value = item
  form.value = { folderId: item.folderId, tags: item.tags || '', note: item.note || '' }
  editVisible.value = true
}

async function saveEdit() {
  saving.value = true
  try {
    await updateFavorite(editing.value.id, { ...form.value })
    editVisible.value = false
    ElMessage.success('已保存')
    await Promise.all([loadList(), loadFolders()])
  } catch (e) {
    ElMessage.warning(e.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function remove(item) {
  try {
    await ElMessageBox.confirm(`取消收藏「${item.title}」？`, '取消收藏', {
      type: 'warning',
      confirmButtonText: '取消收藏',
      cancelButtonText: '再想想'
    })
    await removeFavorite(item.id)
    await Promise.all([loadList(), loadFolders()])
    ElMessage.success('已取消收藏')
  } catch (e) {
    if (e !== 'cancel') ElMessage.warning(e.message || '操作失败')
  }
}

function splitTags(tags) {
  return String(tags).split(/[,，]/).map((t) => t.trim()).filter(Boolean)
}

function formatTime(value) {
  if (!value) return ''
  return String(value).replace('T', ' ').slice(0, 16)
}

onMounted(async () => {
  await loadFolders()
  await loadList()
})
</script>

<style scoped>
.fav-page {
  min-height: 100vh;
  background: var(--bg);
}

.topbar {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 24px;
  background: #fff;
  border-bottom: 1px solid var(--line);
  position: sticky;
  top: 0;
  z-index: 10;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}

.brand-logo {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--brand);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
}

.brand-name {
  font-size: 15px;
  font-weight: 700;
  color: var(--ink);
}

.brand-sub {
  font-size: 11.5px;
  color: var(--ink-3);
}

.nav {
  display: flex;
  gap: 4px;
  margin-left: 20px;
  flex: 1;
}

.nav-item {
  border: none;
  background: transparent;
  padding: 7px 12px;
  border-radius: 8px;
  font-size: 13.5px;
  color: var(--ink-2);
  cursor: pointer;
}

.nav-item:hover {
  background: var(--brand-light);
  color: var(--brand-dark);
}

.nav-item.active {
  background: var(--brand-light);
  color: var(--brand-dark);
  font-weight: 600;
}

.body {
  max-width: 1180px;
  margin: 0 auto;
  padding: 22px 24px 48px;
}

.layout {
  display: grid;
  grid-template-columns: 230px minmax(0, 1fr);
  gap: 20px;
}

.folders {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 12px;
  height: fit-content;
  position: sticky;
  top: 82px;
}

.folders-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  color: var(--ink-3);
  padding: 2px 8px 8px;
}

.folder {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  border: none;
  background: transparent;
  padding: 8px;
  border-radius: 8px;
  font-size: 13px;
  color: var(--ink-2);
  cursor: pointer;
  text-align: left;
}

.folder:hover {
  background: #faf7f3;
}

.folder.on {
  background: var(--brand-light);
  color: var(--brand-dark);
  font-weight: 600;
}

.folder-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.folder-count {
  font-size: 11.5px;
  color: var(--ink-3);
}

.folder-more {
  color: var(--ink-3);
  font-size: 12px;
  padding: 0 2px;
}

.toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}

.filters {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.chip {
  border: 1px solid var(--line);
  background: #fff;
  border-radius: 16px;
  padding: 6px 14px;
  font-size: 13px;
  color: var(--ink-2);
  cursor: pointer;
}

.chip.on {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
}

.search {
  max-width: 260px;
}

.cards {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 200px;
}

.card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 16px 20px;
}

.card:hover {
  border-color: #e2cdb6;
  box-shadow: var(--shadow);
}

.card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--ink-3);
  margin-bottom: 8px;
}

.badge {
  background: var(--brand-light);
  color: var(--brand-dark);
  border-radius: 6px;
  padding: 1px 7px;
  font-size: 11.5px;
}

.folder-tag {
  color: var(--ink-3);
}

.time {
  margin-left: auto;
}

.title {
  margin: 0 0 6px;
  font-size: 15px;
  color: var(--ink);
  line-height: 1.5;
  cursor: pointer;
}

.title:hover {
  color: var(--brand-dark);
}

.excerpt {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--ink-2);
  cursor: pointer;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 8px;
}

.tag {
  font-size: 11.5px;
  color: var(--brand-dark);
  background: #fdf6ef;
  border: 1px solid #f0e0cf;
  border-radius: 5px;
  padding: 1px 7px;
}

.note {
  margin: 8px 0 0;
  font-size: 12.5px;
  color: var(--ink-3);
  background: #faf9f7;
  border-left: 3px solid var(--brand-light);
  padding: 6px 10px;
  border-radius: 4px;
}

.card-foot {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
}

.spacer {
  flex: 1;
}

.unavailable {
  font-size: 11.5px;
  color: #d9534f;
}

.danger {
  color: #d9534f;
}

.pager {
  display: flex;
  justify-content: center;
  padding: 8px 0 0;
}

.detail-body {
  white-space: pre-wrap;
  font-size: 14px;
  line-height: 1.8;
  color: var(--ink);
  margin: 12px 0 16px;
}

.detail-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: var(--ink-3);
}

.detail-sources h4 {
  margin: 0 0 8px;
  font-size: 13px;
  color: var(--ink-2);
}

.detail-source {
  background: #faf9f7;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}

.ds-head {
  display: flex;
  gap: 8px;
  align-items: baseline;
  font-size: 12.5px;
}

.ds-no {
  color: var(--brand);
  font-weight: 700;
}

.ds-title {
  color: var(--ink);
  font-weight: 600;
}

.ds-docno {
  color: var(--ink-3);
}

.ds-snippet {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
}

@media (max-width: 900px) {
  .layout {
    grid-template-columns: 1fr;
  }

  .folders {
    position: static;
    display: flex;
    gap: 8px;
    overflow-x: auto;
    padding: 10px;
  }

  .folders-head {
    display: none;
  }

  .folder {
    width: auto;
    white-space: nowrap;
    background: #faf9f7;
  }

  .nav {
    display: none;
  }

  .toolbar {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .search {
    max-width: none;
  }

  .topbar {
    padding: 10px 14px;
  }

  .body {
    padding: 14px 14px 40px;
  }
}
</style>
