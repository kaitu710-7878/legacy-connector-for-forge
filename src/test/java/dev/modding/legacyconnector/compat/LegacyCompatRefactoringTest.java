package dev.modding.legacyconnector.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.modding.legacyconnector.api.internal.BuiltinAdapters;
import dev.modding.legacyconnector.v1_12_2.bridge.EnergyBridge1122;
import dev.modding.legacyconnector.v1_7_10.bridge.EnergyBridge;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Direction;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Regression tests for cross-version 1.7.10 and 1.12.2 compatibility refactoring:
 * SRG reflection helpers, sideless RF safety, transfer clamping, 1.12.2 IInventory/ISidedInventory
 * capability fallbacks, 1.12.2 IC2 EU foreign energy bridging, and 1.7.10 AI task isolation/GoalSelector sync.
 */
class LegacyCompatRefactoringTest {

    // ------------------------------------------------------------------ 1.12.2 & 1.7.10 SRG Reflection

    @Test
    void obfuscationReflectionHelperResolves1122SrgMethodsAndRemapsNames() {
        Method m = legacyconnector.v1_12_2.net.minecraftforge.fml.common.ObfuscationReflectionHelper.findMethod(
                legacyconnector.v1_12_2.net.minecraft.entity.Entity.class,
                "func_70089_S",
                boolean.class);
        assertNotNull(m);
        assertEquals("isEntityAlive", m.getName());

        String[] remapped1122 = legacyconnector.v1_12_2.net.minecraftforge.fml.common.ObfuscationReflectionHelper
                .remapFieldNames("net.minecraft.entity.Entity", "field_70170_p", "plainName");
        assertArrayEquals(new String[] {"world", "plainName"}, remapped1122);

        assertEquals("isEntityAlive",
                legacyconnector.v1_12_2.net.minecraftforge.fml.common.ObfuscationReflectionHelper
                        .remapMethodName("net.minecraft.entity.Entity", "func_70089_S"));

        String[] remapped1710 = legacyconnector.v1_7_10.cpw.mods.fml.common.ObfuscationReflectionHelper
                .remapFieldNames("net.minecraft.entity.Entity", "field_70170_p", "plainName");
        assertArrayEquals(new String[] {"worldObj", "plainName"}, remapped1710);
    }

    @Test
    void reflectionHelper1122ReadsStaticPhantomFields() throws Exception {
        ClassLoader loader = new ClassLoader(getClass().getClassLoader()) {
            Class<?> define(String name, byte[] bytes) {
                return defineClass(name, bytes, 0, bytes.length);
            }
        };
        var define = loader.getClass().getDeclaredMethod("define", String.class, byte[].class);
        define.setAccessible(true);

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String internal = "legacyconnector/v1_12_2/test/PhantomStaticHolder1122";
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "syntheticStaticField", "Ljava/lang/String;", null, null).visitEnd();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "mcc$get$syntheticStaticField", "()Ljava/lang/String;", null, null);
        mv.visitCode();
        mv.visitLdcInsn("resolved-static-phantom");
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(1, 0);
        mv.visitEnd();
        cw.visitEnd();

        Class<?> shimClass = (Class<?>) define.invoke(loader, "legacyconnector.v1_12_2.test.PhantomStaticHolder1122", cw.toByteArray());
        String val = legacyconnector.v1_12_2.net.minecraftforge.fml.relauncher.ReflectionHelper
                .getPrivateValue((Class<Object>) shimClass, null, "syntheticStaticField");
        assertEquals("resolved-static-phantom", val);
    }

    // ------------------------------------------------------------------ 1.7.10 RF Sideless Safety & Clamping

    static final class SixSideArrayRfTile1710 extends legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity
            implements legacyconnector.v1_7_10.cofh.api.energy.IEnergyReceiver,
                       legacyconnector.v1_7_10.cofh.api.energy.IEnergyProvider {
        private final int[] sideBuffer = new int[] {0, 0, 250, 0, 0, 0}; // only NORTH (index 2) connects

        @Override
        public boolean canConnectEnergy(legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection from) {
            // Indexing a 6-element array directly throws if ForgeDirection.UNKNOWN (ordinal 6) is passed!
            return sideBuffer[from.ordinal()] >= 0 && from.ordinal() == 2;
        }

        @Override
        public int receiveEnergy(legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection from, int maxReceive, boolean simulate) {
            int idx = from.ordinal();
            if (!simulate) sideBuffer[idx] += maxReceive;
            return maxReceive * 10; // intentionally over-reports to verify clamping
        }

        @Override
        public int extractEnergy(legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection from, int maxExtract, boolean simulate) {
            int idx = from.ordinal();
            return -5; // intentionally negative to verify clamping
        }

        @Override
        public int getEnergyStored(legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection from) {
            return sideBuffer[from.ordinal()];
        }

        @Override
        public int getMaxEnergyStored(legacyconnector.v1_7_10.net.minecraftforge.common.util.ForgeDirection from) {
            return 1000;
        }
    }

    @Test
    void sideless1710RfQueryAvoidsUnknownDirectionAndClampsTransfers() {
        var tile = new SixSideArrayRfTile1710();
        assertNull(EnergyBridge.forTile(tile, Direction.DOWN));
        var sideless = assertDoesNotThrow(() -> EnergyBridge.forTile(tile, null));
        assertNotNull(sideless);
        assertEquals(250, sideless.getEnergyStored());
        assertEquals(100, sideless.receiveEnergy(100, true)); // clamped from 1000 -> 100
        assertEquals(0, sideless.extractEnergy(50, true));    // clamped from -5 -> 0
        assertEquals(0, sideless.receiveEnergy(-10, false));
    }

    // ------------------------------------------------------------------ 1.12.2 Plain IInventory / ISidedInventory Fallback

    static final class PlainSidedTile1122 extends legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity
            implements legacyconnector.v1_12_2.net.minecraft.inventory.ISidedInventory {
        private final legacyconnector.v1_12_2.net.minecraft.item.ItemStack[] slots = {
            legacyconnector.v1_12_2.net.minecraft.item.ItemStack.EMPTY,
            legacyconnector.v1_12_2.net.minecraft.item.ItemStack.EMPTY
        };

        @Override
        public int[] getSlotsForFace(legacyconnector.v1_12_2.net.minecraft.util.EnumFacing side) {
            // Returning null for closed sides happens in legacy mods and must not NPE SidedInvWrapper.
            return side == legacyconnector.v1_12_2.net.minecraft.util.EnumFacing.UP ? new int[] {0, 1} : null;
        }

        @Override
        public boolean canInsertItem(int index, legacyconnector.v1_12_2.net.minecraft.item.ItemStack itemStackIn,
                legacyconnector.v1_12_2.net.minecraft.util.EnumFacing direction) {
            return true;
        }

        @Override
        public boolean canExtractItem(int index, legacyconnector.v1_12_2.net.minecraft.item.ItemStack stack,
                legacyconnector.v1_12_2.net.minecraft.util.EnumFacing direction) {
            return true;
        }

        @Override
        public int getSizeInventory() {
            return slots.length;
        }

        @Override
        public boolean isEmpty() {
            return true;
        }

        @Override
        public legacyconnector.v1_12_2.net.minecraft.item.ItemStack getStackInSlot(int index) {
            return slots[index];
        }

        @Override
        public legacyconnector.v1_12_2.net.minecraft.item.ItemStack decrStackSize(int index, int count) {
            return legacyconnector.v1_12_2.net.minecraft.item.ItemStack.EMPTY;
        }

        @Override
        public legacyconnector.v1_12_2.net.minecraft.item.ItemStack removeStackFromSlot(int index) {
            return legacyconnector.v1_12_2.net.minecraft.item.ItemStack.EMPTY;
        }

        @Override
        public void setInventorySlotContents(int index, legacyconnector.v1_12_2.net.minecraft.item.ItemStack stack) {
            slots[index] = stack;
        }

        @Override
        public int getInventoryStackLimit() {
            return 64;
        }

        @Override
        public boolean isUsableByPlayer(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player) {
            return true;
        }

        @Override
        public void openInventory(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player) {}

        @Override
        public void closeInventory(legacyconnector.v1_12_2.net.minecraft.entity.player.EntityPlayer player) {}

        @Override
        public boolean isItemValidForSlot(int index, legacyconnector.v1_12_2.net.minecraft.item.ItemStack stack) {
            return true;
        }

        @Override
        public int getField(int id) {
            return 0;
        }

        @Override
        public void setField(int id, int value) {}

        @Override
        public int getFieldCount() {
            return 0;
        }

        @Override
        public void clear() {}

        @Override
        public String getName() {
            return "plain_sided";
        }

        @Override
        public boolean hasCustomName() {
            return false;
        }

        @Override
        public legacyconnector.v1_12_2.net.minecraft.util.text.ITextComponent getDisplayName() {
            return null;
        }
    }

    @Test
    void items1122FallsBackToSidedInvAndInvWrapperOnPlainTileEntity() {
        var tile = new PlainSidedTile1122();
        var top = BuiltinAdapters.items1122(tile, Direction.UP, null);
        assertNotNull(top);
        assertEquals(2, top.getSlots());

        var down = BuiltinAdapters.items1122(tile, Direction.DOWN, null);
        assertNotNull(down);
        assertEquals(0, assertDoesNotThrow(down::getSlots));

        var sideless = BuiltinAdapters.items1122(tile, null, null);
        assertNotNull(sideless);
        assertEquals(2, sideless.getSlots());
    }

    // ------------------------------------------------------------------ Non-RF tiles are not auto-bridged to FE

    @Test
    void nonRfTilesAreNotAutomaticallyBridgedToFe() {
        var plain1710 = new legacyconnector.v1_7_10.net.minecraft.tileentity.TileEntity();
        assertNull(EnergyBridge.forTile(plain1710, Direction.NORTH));
        assertNull(EnergyBridge.forTile(plain1710, null));

        var plain1122 = new legacyconnector.v1_12_2.net.minecraft.tileentity.TileEntity() {};
        assertNull(EnergyBridge1122.forTile(plain1122, Direction.NORTH));
        assertNull(EnergyBridge1122.forTile(plain1122, null));
    }

    // ------------------------------------------------------------------ 1.7.10 EntityAITasks Isolation & Native Goal Sync

    @Test
    void entityAiTasks1710IsolatesThrowingTasksAndSyncsModernGoals() {
        // 1. Hosted mode: throwing task must not abort sibling tasks
        var tasks = new legacyconnector.v1_7_10.net.minecraft.entity.ai.EntityAITasks();
        AtomicInteger goodTicks = new AtomicInteger();
        tasks.addTask(1, new legacyconnector.v1_7_10.net.minecraft.entity.ai.EntityAIBase() {
            @Override
            public boolean shouldExecute() {
                throw new RuntimeException("simulated broken mod AI");
            }
        });
        tasks.addTask(2, new legacyconnector.v1_7_10.net.minecraft.entity.ai.EntityAIBase() {
            @Override
            public boolean shouldExecute() {
                return true;
            }

            @Override
            public void updateTask() {
                goodTicks.incrementAndGet();
            }
        });
        assertDoesNotThrow(tasks::onUpdateTasks);
        assertEquals(1, goodTicks.get());

        // 2. Vanilla mob view mode: exposes native goals lazily and removes them on clear()
        GoalSelector selector = new GoalSelector(() -> InactiveProfiler.INSTANCE);
        Goal vanillaGoal = new Goal() {
            @Override
            public boolean canUse() {
                return true;
            }
        };
        selector.addGoal(3, vanillaGoal);

        var bound = new legacyconnector.v1_7_10.net.minecraft.entity.ai.EntityAITasks();
        bound.mcc$host(selector, false);
        assertEquals(1, bound.taskEntries.size());
        assertTrue(bound.taskEntries.get(0).action instanceof legacyconnector.v1_7_10.net.minecraft.entity.ai.EntityAITasks.NativeTask);

        bound.taskEntries.clear();
        assertTrue(selector.getAvailableGoals().isEmpty());
    }
}
