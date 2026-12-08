package com.blib.internal.common.molang.expressions;

import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.blib.internal.common.molang.LazyVariable;
import com.blib.internal.common.molang.MolangParser;
import com.blib.internal.common.molang.MolangScope;
import com.blib.internal.common.molang.math.Variable;
import com.blib.internal.common.molang.runtime.MolangSlot;

/**
 * A {@code variable.*} reference whose value lives in the current {@link MolangScope} (the animatable being animated).
 * Unset reads fall back to a global variable on {@link MolangParser}, then 0; writes always go to the scope.
 */
public final class MolangScopedVariable extends Variable implements MolangDefinable, MolangObjectVariable {

    private static final Map<String, MolangScopedVariable> INTERNED = new ConcurrentHashMap<>();

    private final int slot;

    private LazyVariable fallback;

    private int fallbackGeneration = -1;

    private MolangScopedVariable(String normalizedName) {
        super(normalizedName, 0);
        this.slot = MolangParser.scopeSlot(normalizedName);
    }

    /**
     * @param normalizedName a full name such as {@code variable.foo}
     */
    public static MolangScopedVariable of(String normalizedName) {
        return INTERNED.computeIfAbsent(normalizedName, MolangScopedVariable::new);
    }

    @Override
    public double get() {
        var scope = MolangScope.current();

        if (scope.isSet(slot)) {
            return scope.get(slot);
        }

        var global = fallback();
        return global == null ? 0 : global.get();
    }

    @Override
    public void evaluate(MolangSlot out) {
        var scope = MolangScope.current();

        if (scope.isSet(slot)) {
            var object = scope.getObject(slot);

            if (object != null) {
                out.setObject(object);
            } else {
                out.setNumber(scope.get(slot));
            }

            return;
        }

        var global = fallback();
        out.setNumber(global == null ? 0 : global.get());
    }

    @Override
    public void set(double value) {
        MolangScope.current().set(slot, value);
    }

    @Override
    public void setObject(@Nullable Object value) {
        MolangScope.current().setObject(slot, value);
    }

    /**
     * Set in the current scope, or driven globally by code. {@code v.x ?? 1} uses this. An entity reference whose
     * entity has since been garbage collected counts as unset, like Bedrock's stale actor references.
     */
    @Override
    public boolean isDefined() {
        return MolangScope.current().isSet(slot) || fallback() != null;
    }

    private LazyVariable fallback() {
        var generation = MolangParser.drivenGeneration();

        if (generation != fallbackGeneration) {
            this.fallback = MolangParser.drivenVariableOrNull(getName());
            this.fallbackGeneration = generation;
        }

        return fallback;
    }
}
