import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { buildConfirmOptions, destructiveConfirmText, isDestructiveConfirm } from './modal';

describe('modal confirm 删除防误触（Q4）', () => {
  it('识别删除 / 清空 / 强退类确认', () => {
    expect(isDestructiveConfirm('是否确认删除角色「超管」？')).toBe(true);
    expect(isDestructiveConfirm('是否确认清空所有操作日志数据项?')).toBe(true);
    expect(isDestructiveConfirm('是否确认强退名称为“张三”的用户？')).toBe(true);
    expect(isDestructiveConfirm('卸载「某技能」？卸载后成员看不到它。')).toBe(true);
    expect(isDestructiveConfirm('清除后个人内容不可恢复。')).toBe(true);
    expect(isDestructiveConfirm('覆盖已有草稿？')).toBe(true);
    expect(isDestructiveConfirm('发布「任务」？成员即可填报')).toBe(false);
    expect(isDestructiveConfirm('设为默认模型？')).toBe(false);
  });

  it('危险确认文案：删除 / 清空 / 强退分别说清', () => {
    expect(destructiveConfirmText('是否确认删除角色？')).toBe('确认删除');
    expect(destructiveConfirmText('是否确认清空日志？')).toBe('确认清空');
    expect(destructiveConfirmText('是否确认强退名称为“张三”的用户？')).toBe('确认强退');
    expect(destructiveConfirmText('卸载「某技能」？')).toBe('确认卸载');
    expect(destructiveConfirmText('清除后个人内容不可恢复。')).toBe('确认清除');
  });

  it('危险确认：autofocus=false + 红色确认类；普通确认保持原主色与聚焦', () => {
    const del = buildConfirmOptions('是否确认删除用户「张三」？');
    expect(del.autofocus).toBe(false);
    expect(del.confirmButtonClass).toBe('sd-msgbox-danger');
    expect(del.confirmButtonText).toBe('确认删除');

    const normal = buildConfirmOptions('确认发布该任务？');
    expect(normal.autofocus).toBe(true);
    expect(normal.confirmButtonClass).toBe('');
    expect(normal.confirmButtonText).toBe('确定');
  });

  it('源码接线：confirm() 对危险确认把焦点挪到「取消」按钮，样式定义了红字红边', () => {
    const src = fs.readFileSync(path.join(__dirname, 'modal.ts'), 'utf8');
    expect(src).toContain("document.querySelector('.el-message-box')");
    expect(src).toContain('.el-message-box__btns .el-button:not(.el-button--primary)');
    expect(src).toContain('cancel.focus()');
    expect(src).toContain("ElMessageBox.confirm(content, '系统提示', buildConfirmOptions(content))");
    expect(src).toContain("focusConfirmCancelIfNeeded(destructive);");
    const css = fs.readFileSync(path.join(__dirname, '../assets/styles/element-ui.scss'), 'utf8');
    expect(css).toContain('.el-button.sd-msgbox-danger');
  });
});
