package dev.fadem.createserverprotect.mixin;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Safely gates optional Create and Sable mixins by checking whether their target
 * classes exist as resources on the classpath (without loading the classes early).
 */
public class ProtectMixinPlugin implements IMixinConfigPlugin {

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".HopperBlockEntityMixin")) {
            return true;
        }
        if (mixinClassName.endsWith(".CreateWrenchMixin")) {
            return classExists("com.simibubi.create.content.equipment.wrench.WrenchItem");
        }
        if (mixinClassName.endsWith(".StockTickerMixin")) {
            return classExists("com.simibubi.create.content.logistics.stockTicker.StockTickerBlockEntity");
        }
        if (mixinClassName.endsWith(".CreateLogisticsMixin")) {
            return classExists("com.simibubi.create.content.logistics.funnel.FunnelBlockEntity");
        }
        if (mixinClassName.endsWith(".CreateContraptionMixin")) {
            return classExists("com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour");
        }
        if (mixinClassName.endsWith(".SableSublevelMixin")) {
            return classExists("dev.ryanhcode.sable.sublevel.ServerSubLevel");
        }
        return true;
    }

    private static boolean classExists(String fqcn) {
        String resource = fqcn.replace('.', '/') + ".class";
        ClassLoader cl = ProtectMixinPlugin.class.getClassLoader();
        return cl != null && cl.getResource(resource) != null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
