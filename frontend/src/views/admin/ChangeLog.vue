<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2>系统日志</h2>
        <p class="sub">记录产品每一次迭代的功能变更，共 {{ items.length }} 次迭代</p>
      </div>
      <el-button type="primary" @click="openAdd">
        <el-icon style="margin-right: 4px"><Plus /></el-icon>记录新迭代
      </el-button>
    </div>

    <el-empty v-if="!loading && !items.length" description="还没有任何迭代记录" />

    <el-timeline v-else class="timeline">
      <el-timeline-item
        v-for="it in items"
        :key="it.id"
        :timestamp="formatTime(it.createTime) + ' · 记录人 ' + (it.createdBy || '-')"
        placement="top"
        :type="idx(items, it) === 0 ? 'primary' : ''"
      >
        <el-card shadow="never" class="log-card">
          <div class="log-head">
            <el-tag effect="dark" class="ver">{{ it.version }}</el-tag>
            <span class="log-title">{{ it.title }}</span>
            <span class="log-actions">
              <el-button link type="primary" @click="openEdit(it)">编辑</el-button>
              <el-popconfirm title="删除这条迭代记录？" confirm-button-text="删除" cancel-button-text="取消"
                             @confirm="remove(it)">
                <template #reference>
                  <el-button link type="danger">删除</el-button>
                </template>
              </el-popconfirm>
            </span>
          </div>
          <ul class="log-content">
            <li v-for="(line, li) in lines(it.content)" :key="li">{{ line }}</li>
          </ul>
        </el-card>
      </el-timeline-item>
    </el-timeline>

    <el-dialog v-model="dialog" :title="form.id ? '编辑迭代记录' : '记录新迭代'" width="560px">
      <el-form :model="form" label-width="72px">
        <el-form-item label="版本号" required>
          <el-input v-model="form.version" placeholder="如 V2.4" maxlength="20" />
        </el-form-item>
        <el-form-item label="迭代标题" required>
          <el-input v-model="form.title" placeholder="一句话概括本次迭代" maxlength="100" />
        </el-form-item>
        <el-form-item label="变更内容" required>
          <el-input v-model="form.content" type="textarea" :rows="6"
                    placeholder="一行一条变更，换行分隔" maxlength="5000" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { createChangeLog, deleteChangeLog, listChangeLogs, updateChangeLog } from '@/api'

const items = ref([])
const loading = ref(false)
const dialog = ref(false)
const saving = ref(false)
const form = ref({ id: null, version: '', title: '', content: '' })

function idx(list, item) {
  return list.findIndex(x => x.id === item.id)
}

function lines(text) {
  return String(text || '').split(/\r?\n/).map(s => s.trim()).filter(Boolean)
}

function formatTime(t) {
  if (!t) return ''
  return String(t).replace('T', ' ').slice(0, 16)
}

async function load() {
  loading.value = true
  try {
    items.value = (await listChangeLogs()) || []
  } finally {
    loading.value = false
  }
}

function openAdd() {
  form.value = { id: null, version: nextVersion(), title: '', content: '' }
  dialog.value = true
}

function openEdit(it) {
  form.value = { id: it.id, version: it.version, title: it.title, content: it.content }
  dialog.value = true
}

/** 默认版本号：拿最新一条的 V 大版本 +0.1 */
function nextVersion() {
  if (!items.value.length) return 'V1.0'
  const m = String(items.value[0].version || '').match(/V?(\d+)\.(\d+)/)
  if (!m) return 'V1.1'
  return `V${m[1]}.${Number(m[2]) + 1}`
}

async function save() {
  if (!form.value.version.trim() || !form.value.title.trim() || !form.value.content.trim()) {
    ElMessage.warning('版本号、标题、内容都不能为空')
    return
  }
  saving.value = true
  try {
    const payload = {
      version: form.value.version.trim(),
      title: form.value.title.trim(),
      content: form.value.content.trim()
    }
    if (form.value.id) {
      await updateChangeLog(form.value.id, payload)
    } else {
      await createChangeLog(payload)
    }
    ElMessage.success('已保存')
    dialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function remove(it) {
  await deleteChangeLog(it.id)
  ElMessage.success('已删除')
  await load()
}

onMounted(load)
</script>

<style scoped>
.page { padding: 20px 26px; }
.page-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 18px; }
.page-head h2 { margin: 0 0 4px; font-size: 20px; }
.sub { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; }
.timeline { max-width: 760px; padding-left: 6px; margin-top: 8px; }
.log-card :deep(.el-card__body) { padding: 14px 18px; }
.log-head { display: flex; align-items: center; gap: 10px; }
.ver { font-weight: 600; letter-spacing: 0.5px; }
.log-title { font-size: 15px; font-weight: 600; flex: 1; }
.log-actions { white-space: nowrap; }
.log-content { margin: 10px 0 2px; padding-left: 18px; color: var(--el-text-color-regular); }
.log-content li { line-height: 1.9; font-size: 13.5px; }
</style>
