<template>
  <article v-if="report" class="report">
    <header class="rp-head">
      <h2>{{ report.title }}</h2>
      <div class="rp-meta">
        <span>技能：{{ report.skillName }}</span>
        <span>模型：{{ report.model || '—' }}</span>
        <span>耗时：{{ report.latencyMs }} ms</span>
        <el-tag v-if="report.estimate" size="small" type="warning" effect="plain">含经验估算</el-tag>
      </div>
    </header>

    <div v-if="report.estimate" class="rp-warn">
      报告中的金额、占比与工期属于<b>经验估算，不是国家标准要求</b>，请结合实际报价与合同核对。
    </div>

    <p v-if="report.summary" class="rp-summary">{{ report.summary }}</p>

    <section v-for="(s, idx) in report.sections || []" :key="idx" class="rp-section">
      <h3>{{ idx + 1 }}. {{ s.heading }}</h3>

      <div v-if="s.type === 'table'" class="rp-table-wrap">
        <table class="rp-table">
          <thead>
            <tr><th v-for="(c, ci) in s.columns || []" :key="ci">{{ c }}</th></tr>
          </thead>
          <tbody>
            <tr v-for="(row, ri) in s.rows || []" :key="ri">
              <td v-for="(cell, ci) in row" :key="ci">{{ cell }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <ul v-else-if="s.type === 'checklist'" class="rp-checklist">
        <li v-for="(item, ii) in s.items || []" :key="ii">
          <label><input type="checkbox" /> <span>{{ item }}</span></label>
        </li>
      </ul>

      <ol v-else-if="s.type === 'steps'" class="rp-steps">
        <li v-for="(item, ii) in s.items || []" :key="ii">{{ item }}</li>
      </ol>

      <div v-else class="rp-text">
        <p v-for="(item, ii) in s.items || []" :key="ii">{{ item }}</p>
      </div>

      <div v-if="s.citeIds && s.citeIds.length" class="rp-cites">
        依据：
        <button v-for="n in s.citeIds" :key="n" type="button" class="cite-link" @click="scrollToSource(n)">[{{ n }}]</button>
      </div>
    </section>

    <section v-if="report.sources && report.sources.length" class="rp-section rp-sources">
      <h3>溯源原文（{{ report.sources.length }} 条）</h3>
      <div v-for="src in report.sources" :key="src.rankNo" :id="`rp-src-${src.rankNo}`" class="rp-src">
        <div class="rp-src-head">
          <b>[{{ src.rankNo }}] 《{{ src.docTitle || '未命名文档' }}》</b>
          <span v-if="src.docNo">{{ src.docNo }}</span>
          <span class="rp-score">相关度 {{ fmtScore(src.score) }}</span>
        </div>
        <p>{{ src.snippet }}</p>
        <a v-if="src.url" :href="src.url" target="_blank" rel="noopener">查看网页来源 ↗</a>
      </div>
    </section>

    <section v-if="report.disclaimers && report.disclaimers.length" class="rp-disc">
      <h3>免责声明</h3>
      <ul><li v-for="(d, i) in report.disclaimers" :key="i">{{ d }}</li></ul>
    </section>
  </article>
</template>

<script setup>
defineProps({ report: { type: Object, default: null } })

function fmtScore(v) {
  const n = Number(v)
  return Number.isFinite(n) ? n.toFixed(3) : '—'
}

function scrollToSource(n) {
  const el = document.getElementById(`rp-src-${n}`)
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'center' })
}
</script>

<style scoped>
.report {
  background: #fff;
  border: 1px solid var(--line, #e5e7eb);
  border-radius: 12px;
  padding: 22px 24px;
  color: #1f2937;
  line-height: 1.75;
}
.rp-head h2 { font-size: 20px; margin: 0 0 6px; color: #111827; }
.rp-meta { display: flex; flex-wrap: wrap; gap: 14px; font-size: 12px; color: #6b7280; align-items: center; }
.rp-warn {
  margin: 14px 0 0;
  padding: 10px 14px;
  border: 1px solid #fed7aa;
  background: #fff7ed;
  color: #9a3412;
  border-radius: 8px;
  font-size: 13px;
}
.rp-summary {
  margin: 14px 0 4px;
  padding: 12px 16px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  font-size: 14px;
}
.rp-section { margin-top: 24px; }
.rp-section h3 {
  font-size: 15.5px;
  color: #1d4ed8;
  border-left: 4px solid #2563eb;
  padding-left: 10px;
  margin: 0 0 12px;
}
.rp-table-wrap { overflow-x: auto; }
.rp-table { width: 100%; border-collapse: collapse; font-size: 13px; }
.rp-table th, .rp-table td {
  border: 1px solid #dbe2ea;
  padding: 8px 10px;
  text-align: left;
  vertical-align: top;
}
.rp-table th { background: #eff6ff; font-weight: 600; }
.rp-table tr:nth-child(even) td { background: #fafbfc; }
.rp-checklist { list-style: none; padding-left: 0; margin: 0; }
.rp-checklist li { margin: 7px 0; font-size: 13.5px; }
.rp-checklist label { display: flex; gap: 8px; align-items: flex-start; cursor: pointer; }
.rp-steps { padding-left: 22px; font-size: 13.5px; }
.rp-steps li { margin: 6px 0; }
.rp-text p { font-size: 13.5px; margin: 8px 0; white-space: pre-wrap; }
.rp-cites { margin-top: 8px; font-size: 12px; color: #6b7280; }
.cite-link {
  color: #2563eb; margin-right: 6px; background: none; border: none;
  padding: 0; cursor: pointer; font-size: 12px;
}
.cite-link:hover { text-decoration: underline; }
.rp-src {
  border-left: 3px solid #cbd5e1;
  padding: 6px 0 6px 14px;
  margin: 14px 0;
  font-size: 12.5px;
  color: #374151;
}
.rp-src-head { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
.rp-score { color: #2563eb; font-weight: 600; }
.rp-src p { margin: 6px 0; color: #4b5563; }
.rp-src a { color: #2563eb; font-size: 12px; }
.rp-disc { margin-top: 24px; font-size: 12.5px; color: #4b5563; background: #f9fafb; padding: 12px 16px; border-radius: 8px; }
.rp-disc h3 { font-size: 14px; color: #374151; border: none; padding: 0; margin: 0 0 6px; }
.rp-disc ul { padding-left: 18px; margin: 0; }
</style>
