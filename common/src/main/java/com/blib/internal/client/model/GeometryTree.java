package com.blib.internal.client.model;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.List;
import java.util.Map;

public record GeometryTree(
    Map<String, BoneStructure> topLevelBones,
    ModelProperties properties
) {

    public static GeometryTree fromModel(Model model) {
        Map<String, BoneStructure> topLevelBones = new Object2ObjectOpenHashMap<>();
        MinecraftGeometry geometry = model.minecraftGeometry()[0];
        List<Bone> bones = new ObjectArrayList<>(geometry.bones());
        int index = bones.size() - 1;

        if (index < 0) {
            return new GeometryTree(topLevelBones, geometry.modelProperties());
        }

        // Whether a full pass over the remaining bones placed any. A pass that placed none means the rest name a parent
        // that does not exist (or each other in a loop): they become top-level bones instead of looping forever, which
        // froze the loading screen for one broken model in any mod or resource pack.
        var placedThisPass = false;

        while (true) {
            Bone bone = bones.get(index);

            if (bone.parent() == null) {
                topLevelBones.put(bone.name(), new BoneStructure(bone));
                bones.remove(index);
                placedThisPass = true;
            } else {
                BoneStructure structure = findBoneStructureInTree(topLevelBones, bone.parent());

                if (structure != null) {
                    structure.children().put(bone.name(), new BoneStructure(bone));
                    bones.remove(index);
                    placedThisPass = true;
                }
            }

            if (index == 0) {
                if (!placedThisPass) {
                    for (var orphan : bones) {
                        com.blib.mod.BLib.LOGGER.warn(
                            "Model bone '{}' names a parent '{}' that is not in the model; drawn as a top-level bone",
                            orphan.name(),
                            orphan.parent()
                        );
                        topLevelBones.put(orphan.name(), new BoneStructure(orphan));
                    }
                    break;
                }

                placedThisPass = false;
                index = bones.size() - 1;

                if (index == -1)
                    break;
            } else {
                index--;
            }
        }

        return new GeometryTree(topLevelBones, geometry.modelProperties());
    }

    private static BoneStructure findBoneStructureInTree(Map<String, BoneStructure> bones, String boneName) {
        for (BoneStructure entry : bones.values()) {
            if (boneName.equals(entry.self().name()))
                return entry;

            BoneStructure subStructure = findBoneStructureInTree(entry.children(), boneName);

            if (subStructure != null)
                return subStructure;
        }

        return null;
    }
}
