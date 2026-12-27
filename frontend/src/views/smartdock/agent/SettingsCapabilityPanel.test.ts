import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const source = fs.readFileSync(path.join(HERE, 'SettingsCapabilityPanel.vue'), 'utf8');

describe('设置壳能力分节宿主适配', () => {
  it('只读技能分支支持 ?skill= 深链选中与详情', () => {
    expect(source).toContain("import { useRoute } from 'vue-router'");
    expect(source).toContain('route.query.skill');
    expect(source).toContain('function deepSkillId()');
    expect(source).toContain('const prefer = deepSkillId()');
    expect(source).toContain('void openReadSkill(prefer)');
    expect(source).toContain('async function openReadSkill(');
    expect(source).toContain('getAssistantSkillDetailView(');
    expect(source).toContain('normalizeSkillDetail(');
    expect(source).toContain('const readSkillId = ref');
    expect(source).toContain('readSkillId === s.id');
    expect(source).toContain('v-if="readSkill"');
    expect(source).toContain('() => route.query.skill');
  });

  it('只读技能列表与详情优先展示后端 summary，空时回落技能自己的说明', () => {
    expect(source).toContain("s.summary || s.desc || '暂无说明'");
    expect(source).toContain("readSkill.summary || readSkill.desc || '暂无说明'");
  });

  it('嵌入可编辑 SkillLibrary：传入 workspaceMode 并暴露 confirmLeave 给设置壳', () => {
    expect(source).toContain('ref="skillLib"');
    expect(source).toContain(':workspace-mode="true"');
    expect(source).toContain('const skillLib = ref');
    expect(source).toContain('skillLib.value?.confirmLeave()');
    expect(source).toContain('defineExpose({ confirmLeave })');
  });

  it('卸载时 alive 置 false 并取消在途请求（不再是恒为 true 的 const）', () => {
    expect(source).toContain('let alive = true;');
    expect(source).not.toContain('const alive = true;');
    expect(source).toContain("import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';");
    expect(source).toContain('const activeTracks = new Set<() => void>();');
    expect(source).toContain('activeTracks.add(cancel);');
    expect(source).toContain('activeTracks.delete(cancel);');
    expect(source).toMatch(
      /onBeforeUnmount\(\(\) => \{\s*alive = false;\s*for \(const cancel of activeTracks\) cancel\(\);\s*activeTracks\.clear\(\);\s*\}\);/
    );
  });
});
