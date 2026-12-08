<template>
  <div v-if="card" class="skill-card">
    <div class="sc-icon"><el-icon :size="18"><MagicStick /></el-icon></div>
    <div class="sc-body">
      <div class="sc-title">
        已识别内置技能：<strong>{{ card.name }}</strong>
        <span class="sc-conf">匹配度 {{ (card.confidence * 100).toFixed(0) }}%</span>
      </div>
      <div class="sc-reason">{{ card.reason }}</div>
      <div class="sc-tip">技能会生成带表格 / 清单 / 国标溯源的结构化报告，可导出 Markdown、HTML 或打印为 PDF。</div>
    </div>
    <el-button type="primary" size="small" plain @click="$emit('open', card)">
      生成结构化报告
    </el-button>
  </div>
</template>

<script setup>
import { MagicStick } from '@element-plus/icons-vue'

defineProps({ card: { type: Object, default: null } })
defineEmits(['open'])
</script>

<style scoped>
.skill-card {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 10px 0 4px;
  padding: 12px 14px;
  border: 1px solid #d9e5f7;
  background: linear-gradient(90deg, #f5f9ff, #ffffff);
  border-radius: 10px;
}
.sc-icon {
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 9px;
  background: #2563eb;
  color: #fff;
}
.sc-body { flex: 1; min-width: 0; }
.sc-title { font-size: 13px; color: #1f2937; }
.sc-title strong { color: #1d4ed8; }
.sc-conf {
  margin-left: 8px;
  font-size: 11px;
  color: #2563eb;
  background: #e8f0ff;
  padding: 1px 7px;
  border-radius: 10px;
}
.sc-reason { font-size: 12px; color: #4b5563; margin-top: 3px; }
.sc-tip { font-size: 11.5px; color: #9ca3af; margin-top: 3px; }
@media (max-width: 640px) {
  .skill-card { flex-wrap: wrap; }
  .skill-card .el-button { width: 100%; }
}
</style>
