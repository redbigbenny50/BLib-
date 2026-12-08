package com.blib.api.client.render.v1.dismemberment;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maps a vanilla model class or interface to a {@link ModelPartResolver}. {@link #resolve(EntityModel, String)} picks
 * the most specific match from the class hierarchy, then interfaces, and caches it per model class.
 */
public final class ModelPartResolverRegistry {

    private static final ModelPartResolver<Object> NONE = (model, name) -> null;

    private static final ConcurrentHashMap<Class<?>, ModelPartResolver<?>> REGISTERED = new ConcurrentHashMap<>();

    private static final ConcurrentHashMap<Class<?>, ModelPartResolver<?>> RESOLVED_CACHE = new ConcurrentHashMap<>();

    private ModelPartResolverRegistry() {}

    public static <M> void register(Class<M> modelClass, ModelPartResolver<M> resolver) {
        REGISTERED.put(modelClass, resolver);
        // Invalidate the cache so previously-cached "no resolver" answers don't stick around after a late registration.
        RESOLVED_CACHE.clear();
    }

    private static final org.slf4j.Logger LOGGER =
        org.slf4j.LoggerFactory.getLogger(ModelPartResolverRegistry.class);

    /** Model classes already reported as unresolvable - warn once, not once per frame. */
    private static final java.util.Set<Class<?>> WARNED_MODELS =
        java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    public static @Nullable ModelPart resolve(EntityModel<?> model, String partName) {
        var resolver = resolverFor(model.getClass());

        if (resolver == NONE) {
            return null;
        }

        @SuppressWarnings({ "unchecked", "rawtypes" })
        var typed = (ModelPartResolver) resolver;

        // An unrecognised model must never crash the client. Built-in resolvers walk a hard-coded part hierarchy and
        // ModelPart.getChild throws when a part is missing, which happens whenever a mod or pack replaces a vanilla
        // model. Failing to resolve just means the model cannot be dismembered, the same as having no resolver.
        // Caught here once so no resolver added later can reintroduce the crash.
        try {
            return typed.find(model, partName);
        } catch (RuntimeException exception) {
            if (WARNED_MODELS.add(model.getClass())) {
                LOGGER.warn(
                    "BLib: {} does not match the expected part layout - dismemberment is disabled for it.",
                    model.getClass().getName(),
                    exception
                );
            }

            return null;
        }
    }

    private static ModelPartResolver<?> resolverFor(Class<?> modelClass) {
        var cached = RESOLVED_CACHE.get(modelClass);

        if (cached != null) {
            return cached;
        }

        var found = lookup(modelClass);
        var toCache = found != null ? found : NONE;
        RESOLVED_CACHE.put(modelClass, toCache);
        return toCache;
    }

    private static @Nullable ModelPartResolver<?> lookup(Class<?> modelClass) {
        // Class chain first — most specific match wins.
        for (Class<?> c = modelClass; c != null && c != Object.class; c = c.getSuperclass()) {
            var r = REGISTERED.get(c);

            if (r != null) {
                return r;
            }
        }

        // Then interfaces (BFS so closer interfaces win over further ancestors).
        var visited = new HashSet<Class<?>>();
        var queue = new ArrayDeque<Class<?>>();
        queue.add(modelClass);

        while (!queue.isEmpty()) {
            var c = queue.poll();

            if (!visited.add(c)) {
                continue;
            }

            for (var iface : c.getInterfaces()) {
                var r = REGISTERED.get(iface);

                if (r != null) {
                    return r;
                }

                queue.add(iface);
            }

            var sup = c.getSuperclass();

            if (sup != null) {
                queue.add(sup);
            }
        }

        return null;
    }
}
