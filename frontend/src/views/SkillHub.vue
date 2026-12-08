<template>
  <div class="skill-page">
    <header class="topbar">
      <div class="tb-left">
        <el-button text :icon="ArrowLeft" @click="router.push('/')">返回问答</el-button>
        <div class="tb-title">内置技能广场</div>
        <div class="tb-sub">按装修场景生成带国标溯源的结构化报告，可导出与回看</div>
      </div>
      <UserMenu />
    </header>

    <main class="wrap">
      <section class="catalog card">
        <div class="card-head">
          <h2>选择技能</h2>
          <span>系统也会在问答页根据问题自动识别，点击卡片即可一键生成</span>
        </div>
        <div class="grid">
          <button v-for="s in skills" :key="s.code" type="button" class="skill-tile"
                  :class="{ active: activeCode === s.code }" @click="selectSkill(s.code)">
            <div class="tile-top">
              <span class="tile-cat">{{ s.category }}</span>
              <span v-if="s.estimate" class="tile-est">经验估算</span>
            </div>
            <div class="tile-name">{{ s.name }}</div>
            <div class="tile-desc">{{ s.description }}</div>
            <div class="tile-eg">{{ (s.examples || [])[0] }}</div>
          </button>
        </div>
      </section>

      <div class="cols">
        <section class="card form-card">
          <div class="card-head"><h2>运行参数</h2><span>带 <i>*</i> 为必填，缺项会先追问而不生成空报告</span></div>

          <el-form label-position="top" class="param-form">
            <el-form-item v-for="p in activeSkill ? activeSkill.params : []" :key="p.key"
                          :label="p.label + (p.unit ? '（' + p.unit + '）' : '')" :required="p.required">
              <el-select v-if="p.type === 'select'" v-model="form[p.key]" clearable
                         :placeholder="'请选择' + p.label" style="width: 100%">
                <el-option v-for="o in p.options || []" :key="o" :label="o" :value="o" />
              </el-select>
              <el-input v-else v-model="form[p.key]" :type="p.type === 'number' ? 'number' : 'text'"
                        :placeholder="p.placeholder || ('请输入' + p.label)" clearable />
            </el-form-item>

            <el-form-item label="补充问题（可选）">
              <el-input v-model="question" type="textarea" :rows="2" maxlength="500" show-word-limit
                        placeholder="例如：89平三室，20万预算怎么分配？系统会自动从问题里提取面积与预算" />
            </el-form-item>

            <el-form-item>
              <el-switch v-model="useHouse" active-text="结合「我的房屋」档案自动补参数" />
            </el-form-item>
          </el-form>

          <div v-if="result && result.status === 'NEED_PARAMS'" class="ask-box">
            <div class="ask-title">还需补充 {{ (result.missingParams || []).length }} 项参数</div>
            <ul><li v-for="(q, i) in result.questions || []" :key="i">{{ q }}</li></ul>
            <p>填好后点「继续执行」，已收集的参数不会丢失。</p>
          </div>
          <div v-else-if="result && result.status === 'NO_HIT'" class="no-hit-box">
            {{ result.message }}
          </div>

          <div class="form-actions">
            <el-button type="primary" :loading="running" :disabled="!activeCode" @click="doRun">
              {{ result && result.status === 'NEED_PARAMS' ? '继续执行' : '生成结构化报告' }}
            </el-button>
            <el-button :disabled="running" @click="resetRun">重置</el-button>
            <span v-if="runId" class="run-tip">本次运行 #{{ runId }}</span>
          </div>
        </section>

        <section class="card result-card">
          <div class="card-head">
            <h2>结构化报告</h2>
            <div v-if="report" class="export-actions">
              <el-button size="small" plain @click="download('md')">导出 Markdown</el-button>
              <el-button size="small" plain @click="download('html')">导出 HTML</el-button>
              <el-button size="small" plain @click="printPdf">打印 / 另存 PDF</el-button>
            </div>
          </div>

          <div v-if="!report" class="empty">
            <div class="empty-icon">📋</div>
            <p>选择技能、填好参数后点击「生成结构化报告」</p>
            <p class="empty-sub">报告含表格、清单、步骤与逐条国标溯源（相关度显示具体数值），生成后自动保存，可随时回看。</p>
          </div>
          <div v-else class="report-scroll">
            <SkillReportView :report="report" />
            <div class="report-foot">
              报告已保存为快照（#{{ runId }}），回看与导出都不会重新调用大模型。
            </div>
          </div>
        </section>
      </div>

      <section class="card history-card">
        <div class="card-head">
          <h2>我的报告</h2>
          <el-button size="small" text :icon="Refresh" @click="loadRuns">刷新</el-button>
        </div>
        <div v-if="!runs.length" class="history-empty">暂无历史报告</div>
        <div v-else class="history-list">
          <div v-for="r in runs" :key="r.id" class="history-row">
            <span class="h-code">{{ r.skillName }}</span>
            <span class="h-title" :title="r.title">{{ r.title }}</span>
            <span v-if="r.estimate" class="h-est">经验估算</span>
            <span class="h-time">{{ fmtTime(r.createTime) }}</span>
            <el-button size="small" text type="primary" @click="openRun(r.id)">查看</el-button>
            <el-button size="small" text type="danger" @click="removeRun(r.id)">删除</el-button>
          </div>
        </div>
      </section>
    </main>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { TOKEN_KEY } from '@/utils/request'
import {
  deleteSkillRun, listSkills, runSkill, skillExportUrl, skillRunDetail, skillRuns
} from '@/api'
import UserMenu from '@/components/UserMenu.vue'
import SkillReportView from '@/components/SkillReportView.vue'

const route = useRoute()
const router = useRouter()

const skills = ref([])
const activeCode = ref('')
const form = reactive({})
const question = ref('')
const useHouse = ref(false)
const running = ref(false)
const result = ref(null)
const runId = ref(null)
const runs = ref([])

const activeSkill = computed(() => skills.value.find((s) => s.code === activeCode.value) || null)
const report = computed(() => result.value?.report || null)

onMounted(async () => {
  await loadSkills()
  await loadRuns()
  const qSkill = route.query.skill ? String(route.query.skill).toUpperCase() : ''
  if (qSkill && skills.value.some((s) => s.code === qSkill)) {
    activeCode.value = qSkill
  }
  if (route.query.question) question.value = String(route.query.question)
  const auto = route.query.auto === '1'
  // 清掉 query，避免刷新页面时重复触发生成
  if (qSkill || route.query.question) router.replace({ path: '/skills' })
  if (auto && activeCode.value) {
    await nextTick()
    doRun()
  }
})

async function loadSkills() {
  try {
    skills.value = await listSkills()
    if (!activeCode.value && skills.value.length) activeCode.value = skills.value[0].code
  } catch (e) {
    ElMessage.error('技能目录加载失败：' + (e.message || '请稍后重试'))
  }
}

async function loadRuns() {
  try {
    runs.value = await skillRuns()
  } catch (e) {
    // 历史列表失败不阻断主流程
  }
}

function selectSkill(code) {
  if (activeCode.value !== code) {
    activeCode.value = code
    Object.keys(form).forEach((k) => delete form[k])
    result.value = null
    runId.value = null
  }
}

function resetRun() {
  result.value = null
  runId.value = null
  Object.keys(form).forEach((k) => delete form[k])
  question.value = ''
}

async function doRun() {
  if (!activeCode.value || running.value) return
  running.value = true
  try {
    const payload = {
      skillCode: activeCode.value,
      question: question.value.trim() || null,
      params: { ...form },
      runId: runId.value,
      useHouse: useHouse.value,
      sessionId: null
    }
    const res = await runSkill(payload)
    result.value = res
    runId.value = res.runId
    // 服务端可能从问题里解析出面积/预算，回填表单让用户看到实际生效的参数
    if (res.collected) {
      Object.entries(res.collected).forEach(([k, v]) => {
        if (v !== null && v !== undefined && form[k] === undefined) form[k] = String(v)
      })
    }
    if (res.status === 'DONE') {
      ElMessage.success('报告已生成并保存')
      await loadRuns()
    } else if (res.status === 'NO_HIT') {
      ElMessage.warning('未检索到相关规范依据，本次不生成报告')
    }
    // NEED_PARAMS 时保留追问卡片，表单已带出已收集参数
  } catch (e) {
    ElMessage.error('生成失败：' + (e.message || '请稍后重试'))
  } finally {
    running.value = false
  }
}

async function openRun(id) {
  try {
    const res = await skillRunDetail(id)
    result.value = res
    runId.value = res.runId
    const code = res.skillCode
    if (code && skills.value.some((s) => s.code === code)) activeCode.value = code
    nextTick(() => document.querySelector('.result-card')?.scrollIntoView({ behavior: 'smooth' }))
  } catch (e) {
    ElMessage.error('报告读取失败：' + (e.message || '请稍后重试'))
  }
}

async function removeRun(id) {
  try {
    await ElMessageBox.confirm('确定删除这份报告快照？删除后不可恢复。', '删除报告', { type: 'warning' })
  } catch (e) {
    return
  }
  try {
    await deleteSkillRun(id)
    if (runId.value === id) {
      result.value = null
      runId.value = null
    }
    await loadRuns()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error('删除失败：' + (e.message || '请稍后重试'))
  }
}

async function fetchExport(format) {
  const resp = await fetch(skillExportUrl(runId.value, format), {
    headers: { Authorization: 'Bearer ' + (localStorage.getItem(TOKEN_KEY) || '') }
  })
  if (!resp.ok) throw new Error('HTTP ' + resp.status)
  return await resp.blob()
}

async function download(format) {
  if (!runId.value) return
  try {
    const blob = await fetchExport(format)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `skill_${activeCode.value.toLowerCase()}_${runId.value}.${format === 'html' ? 'html' : 'md'}`
    document.body.appendChild(a)
    a.click()
    a.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1500)
    ElMessage.success('已导出文件')
  } catch (e) {
    ElMessage.error('导出失败：' + (e.message || '请稍后重试'))
  }
}

async function printPdf() {
  if (!runId.value) return
  try {
    const blob = await fetchExport('html')
    const url = URL.createObjectURL(blob)
    const win = window.open(url, '_blank')
    if (!win) {
      ElMessage.warning('浏览器拦截了新窗口，请先导出 HTML 再打印')
      return
    }
    win.onload = () => win.print()
    setTimeout(() => URL.revokeObjectURL(url), 60000)
  } catch (e) {
    ElMessage.error('打印失败：' + (e.message || '请稍后重试'))
  }
}

function fmtTime(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 16)
}
</script>

<style scoped>
.skill-page { min-height: 100vh; background: #f7f6f4; }
.topbar {
  display: flex; align-items: center; justify-content: space-between;
  padding: 12px 24px; background: #fff; border-bottom: 1px solid var(--line, #e5e7eb);
}
.tb-left { display: flex; align-items: center; gap: 14px; min-width: 0; }
.tb-title { font-size: 16px; font-weight: 600; color: #1f2937; white-space: nowrap; }
.tb-sub { font-size: 12px; color: #9ca3af; }
.wrap { max-width: 1280px; margin: 0 auto; padding: 20px 24px 48px; }
.card { background: #fff; border: 1px solid var(--line, #e5e7eb); border-radius: 12px; padding: 18px 20px; margin-bottom: 18px; }
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 14px; flex-wrap: wrap; }
.card-head h2 { font-size: 15px; margin: 0; color: #1f2937; }
.card-head span { font-size: 12px; color: #9ca3af; }
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 12px; }
.skill-tile {
  text-align: left; border: 1px solid #e5e7eb; background: #fff; border-radius: 10px;
  padding: 12px 14px; cursor: pointer; transition: all .15s; color: #1f2937;
}
.skill-tile:hover { border-color: #93b4f5; box-shadow: 0 2px 10px rgba(37, 99, 235, .08); }
.skill-tile.active { border-color: #2563eb; background: #f5f9ff; box-shadow: 0 0 0 2px rgba(37, 99, 235, .12); }
.tile-top { display: flex; justify-content: space-between; margin-bottom: 6px; }
.tile-cat { font-size: 11px; color: #2563eb; background: #e8f0ff; padding: 1px 7px; border-radius: 8px; }
.tile-est { font-size: 11px; color: #9a3412; background: #fff1e3; padding: 1px 7px; border-radius: 8px; }
.tile-name { font-size: 14px; font-weight: 600; margin-bottom: 4px; }
.tile-desc { font-size: 12px; color: #6b7280; line-height: 1.55; min-height: 38px; }
.tile-eg { font-size: 11.5px; color: #9ca3af; margin-top: 6px; font-style: italic; }
.cols { display: grid; grid-template-columns: 340px minmax(0, 1fr); gap: 18px; align-items: start; }
.param-form :deep(.el-form-item) { margin-bottom: 14px; }
.param-form :deep(.el-form-item__label) { font-size: 12.5px; padding-bottom: 4px; }
.card-head i { color: #d9534f; font-style: normal; }
.ask-box, .no-hit-box { border-radius: 8px; padding: 10px 14px; font-size: 12.5px; margin-bottom: 12px; }
.ask-box { background: #fff7ed; border: 1px solid #fed7aa; color: #9a3412; }
.no-hit-box { background: #f3f4f6; border: 1px solid #e5e7eb; color: #4b5563; }
.ask-title { font-weight: 600; margin-bottom: 4px; }
.ask-box ul { padding-left: 18px; margin: 4px 0; }
.ask-box p { margin: 4px 0 0; color: #b45309; }
.form-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 6px; }
.run-tip { font-size: 11.5px; color: #9ca3af; }
.export-actions { display: flex; gap: 6px; flex-wrap: wrap; }
.empty { text-align: center; padding: 48px 16px; color: #9ca3af; }
.empty-icon { font-size: 34px; margin-bottom: 10px; }
.empty p { margin: 4px 0; font-size: 13px; }
.empty-sub { font-size: 12px; color: #b0b6c0; max-width: 420px; margin: 8px auto 0; line-height: 1.6; }
.report-scroll { max-height: none; }
.report-foot { font-size: 11.5px; color: #9ca3af; margin-top: 10px; text-align: right; }
.history-empty { font-size: 13px; color: #9ca3af; padding: 12px 0; }
.history-row { display: flex; align-items: center; gap: 10px; padding: 8px 0; border-bottom: 1px solid #f1f2f4; font-size: 12.5px; }
.history-row:last-child { border-bottom: none; }
.h-code { color: #2563eb; background: #e8f0ff; padding: 2px 8px; border-radius: 8px; white-space: nowrap; }
.h-title { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #374151; }
.h-est { color: #9a3412; background: #fff1e3; padding: 1px 7px; border-radius: 8px; white-space: nowrap; }
.h-time { color: #9ca3af; white-space: nowrap; }
@media (max-width: 980px) {
  .cols { grid-template-columns: 1fr; }
  .tb-sub { display: none; }
  .wrap { padding: 14px; }
}
</style>
