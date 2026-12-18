import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('能力组件宿主适配（设置壳内嵌）', () => {
  const library = read('./SkillLibrary.vue');
  const install = read('./SkillInstallPanel.vue');
  const settingsCap = read('../../agent/SettingsCapabilityPanel.vue');
  const capsPage = read('./index.vue');

  it('SkillLibrary 优先读 workspaceMode，缺省再回退 route.meta.agentChild', () => {
    expect(library).toContain('workspaceMode?: boolean');
    expect(library).toMatch(/const inWorkspace = computed\(\(\) => props\.workspaceMode \?\? route\.meta\.agentChild === true\)/);
    expect(library).toContain(':class="{ \'cap-skill--ws\': inWorkspace }"');
    expect(settingsCap).toContain(':workspace-mode="true"');
  });

  it('设置壳内不跳 /agent：SkillLibrary 按宿主上下文把 navigateOnCreator 关掉，旧宿主保持默认', () => {
    expect(library).toContain(':navigate-on-creator="!inWorkspace"');
    expect(install).toContain('navigateOnCreator?: boolean');
    expect(install).toContain('navigateOnCreator: true');
    expect(install).toContain("emit('creator-requested')");
    const fn = install.slice(install.indexOf('function goSkillCreator()'), install.indexOf('onMounted('));
    const guardAt = fn.indexOf('if (!props.navigateOnCreator)');
    const pushAt = fn.indexOf("router.push('/agent')");
    expect(guardAt).toBeGreaterThan(-1);
    expect(pushAt).toBeGreaterThan(guardAt);
    expect(fn.slice(guardAt, pushAt)).toContain('return;');
    // 旧后台 / 旧能力中心直接挂 SkillInstallPanel 时不传该 prop，默认仍跳 /agent
    expect(capsPage).toContain('<SkillInstallPanel :can-manage="canEditSkills" @changed="onSkillsPanelChanged" />');
  });
});
