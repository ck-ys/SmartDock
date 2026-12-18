import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const source = fs.readFileSync(path.join(HERE, 'resetPwd.vue'), 'utf8');

describe('修改密码表单内嵌关闭（设置壳）', () => {
  it('默认行为保持不变：非内嵌时仍调用 $tab.closePage()', () => {
    expect(source).toContain('const props = defineProps<{ embedded?: boolean }>()');
    expect(source).toContain("const emit = defineEmits<{ (e: 'close'): void }>()");
    const closeFn = source.slice(source.indexOf('const close = () => {'));
    expect(closeFn).toContain('if (props.embedded)');
    expect(closeFn).toContain("emit('close')");
    expect(closeFn).toContain('proxy?.$tab.closePage()');
  });

  it('内嵌分支先返回，不调用 $tab.closePage()', () => {
    const closeFn = source.slice(source.indexOf('const close = () => {'));
    const embeddedAt = closeFn.indexOf('if (props.embedded)');
    const returnAt = closeFn.indexOf('return;', embeddedAt);
    const closePageAt = closeFn.indexOf('proxy?.$tab.closePage()');
    expect(embeddedAt).toBeGreaterThan(-1);
    expect(returnAt).toBeGreaterThan(embeddedAt);
    expect(closePageAt).toBeGreaterThan(returnAt);
  });

  it('个人中心默认用法未变（不带 embedded、不监听 close）', () => {
    const profile = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8');
    expect(profile).toContain('<resetPwd />');
  });
});
