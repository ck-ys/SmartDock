package com.smartdock.shared.deployment.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassVisitor;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「改部署形态」与「建租户 / 加成员 / 分配角色」互斥的接线守卫（计划 §3.7：降级与加人 / 建租户要互斥）。
 *
 * <p>这几个服务类依赖十几个 Mapper，起真库跑一遍代价太大；这里直接读编译出来的字节码，
 * 钉住「事务方法的第一条调用就是拿形态锁」——锁拿晚了（先插了数据再拿）或被改名删掉，都会红。</p>
 *
 * <p>只证明「调了」，不证明「在同一事务里」：调用方都带 {@code @Transactional}，靠
 * {@code DeploymentServiceTest} 与活体交错验证补另一半。</p>
 *
 * @author smartdock
 */
@Tag("local")
class DeploymentLockWiringTest {

    private static final String LOCK = "com/smartdock/shared/deployment/service/DeploymentService.lockMode";
    private static final String CORE = "com/smartdock/shared/module/service/TenantCoreProvisioners.runAll";
    private static final String TENANT_IMPL = "org/dromara/system/service/impl/SysTenantServiceImpl";
    private static final String USER_IMPL = "org/dromara/system/service/impl/SysUserServiceImpl";
    private static final String ROLE_IMPL = "org/dromara/system/service/impl/SysRoleServiceImpl";
    private static final String DEPLOYMENT = "com/smartdock/shared/deployment/service/DeploymentService";

    @Test
    void 建租户_第一条调用就是拿形态锁_建完主记录跑核心初始化() throws IOException {
        List<String> calls = calls(TENANT_IMPL, "insertByBo");

        assertEquals(LOCK, calls.get(0), "形态锁必须排在最前面，不能先插租户再拿锁");
        assertTrue(calls.contains(CORE), "建租户要在同一事务里跑核心初始化（模块开关五行）");
        assertTrue(calls.indexOf(LOCK) < calls.indexOf(CORE), "先拿锁再初始化");
    }

    @Test
    void 加成员和分配角色_第一条调用就是拿形态锁() throws IOException {
        assertEquals(LOCK, calls(USER_IMPL, "insertUser").get(0), "加成员");
        assertEquals(LOCK, calls(USER_IMPL, "insertUserAuth").get(0), "分配角色");
        assertEquals(LOCK, calls(USER_IMPL, "updateUser").get(0), "编辑用户（可能同时改角色）");
        assertEquals(LOCK, calls(USER_IMPL, "updateUserStatus").get(0), "停用 / 启用用户（改启用账号数）");
        assertEquals(LOCK, calls(ROLE_IMPL, "insertAuthUsers").get(0), "按角色批量授权用户");
    }

    @Test
    void 改形态_先拿形态锁_再锁那一行() throws IOException {
        List<String> calls = calls(DEPLOYMENT, "changeMode");

        assertEquals("com/smartdock/shared/deployment/mapper/SysDeploymentMapper.lockMode", calls.get(0));
        assertEquals("com/smartdock/shared/deployment/mapper/SysDeploymentMapper.selectRowForUpdate", calls.get(1));
    }

    @Test
    void 形态锁方法本身只调数据层的lockMode() throws IOException {
        assertEquals(List.of("com/smartdock/shared/deployment/mapper/SysDeploymentMapper.lockMode"),
            calls(DEPLOYMENT, "lockMode"));
    }

    @Test
    void 被守卫的四个方法都存在_不是方法改名后守卫空转() throws IOException {
        assertTrue(methodExists(TENANT_IMPL, "insertByBo"));
        assertTrue(methodExists(USER_IMPL, "insertUser"));
        assertTrue(methodExists(USER_IMPL, "insertUserAuth"));
        assertTrue(methodExists(USER_IMPL, "updateUser"));
        assertTrue(methodExists(USER_IMPL, "updateUserStatus"));
        assertTrue(methodExists(ROLE_IMPL, "insertAuthUsers"));
        assertTrue(methodExists(DEPLOYMENT, "changeMode"));
    }

    /** 某个方法体里按顺序出现的方法调用（内部类名.方法名） */
    private static List<String> calls(String internalName, String methodName) throws IOException {
        List<String> calls = new ArrayList<>();
        read(internalName).accept(new MethodCollector(methodName, calls), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        assertTrue(!calls.isEmpty(), internalName + "#" + methodName + " 没有找到或方法体是空的");
        return calls;
    }

    private static boolean methodExists(String internalName, String methodName) throws IOException {
        List<String> names = new ArrayList<>();
        read(internalName).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                names.add(name);
                return null;
            }
        }, ClassReader.SKIP_CODE);
        return names.contains(methodName);
    }

    private static ClassReader read(String internalName) throws IOException {
        try (InputStream in = DeploymentLockWiringTest.class.getClassLoader().getResourceAsStream(internalName + ".class")) {
            assertTrue(in != null, "找不到编译产物 " + internalName);
            return new ClassReader(in);
        }
    }

    private static final class MethodCollector extends ClassVisitor {

        private final String methodName;
        private final List<String> calls;

        MethodCollector(String methodName, List<String> calls) {
            super(Opcodes.ASM9);
            this.methodName = methodName;
            this.calls = calls;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            if (!name.equals(methodName)) {
                return null;
            }
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public void visitMethodInsn(int opcode, String owner, String invokedName, String invokedDescriptor,
                                            boolean isInterface) {
                    calls.add(owner + "." + invokedName);
                }
            };
        }
    }
}
