// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 S2Arm contributors
package org.s2arm.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 只测驱动目录和原生端读取的选择文件，夹具不包含可加载的驱动。 */
public final class GpuDriverStoreTest {
    private static Path add(Path root, String name) throws IOException {
        Path driver = Files.createDirectories(root.resolve(name));
        Files.writeString(driver.resolve("meta.json"), "{\"libraryName\":\"vulkan.so\"}");
        return Files.writeString(driver.resolve("vulkan.so"), "fixture");
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("s2a-driver-store");
        try {
            Path root = tmp.resolve("installed"), external = tmp.resolve("choice");
            Path b = add(root, "Turnip-B");
            add(root, "Turnip-A");
            add(root, ".work-123");
            add(root, "Turnip-C.old-12345");
            Files.delete(add(root, "Missing"));
            Files.createSymbolicLink(root.resolve("Alias"), root.resolve("Turnip-A"));
            if (!GpuDriverStore.installed(root.toFile()).equals(List.of("Turnip-A", "Turnip-B")))
                throw new AssertionError("only complete, installed drivers should be listed");
            Path choice = external.resolve("selected.txt");
            for (String name : List.of("Turnip-A", "Turnip-B", "Turnip-A")) {
                GpuDriverStore.select(root.toFile(), external.toFile(), name);
                if (!Files.readString(choice).equals(name + "\n")) throw new AssertionError("native selection file");
            }
            Files.delete(b);
            for (String name : List.of("Turnip-B", "Alias", "../installed/Turnip-A", ".work-123", "Missing")) {
                try {
                    GpuDriverStore.select(root.toFile(), external.toFile(), name);
                    throw new AssertionError("stale or invalid choice accepted: " + name);
                } catch (IOException expected) {
                    if (!Files.readString(choice).equals("Turnip-A\n")) throw new AssertionError("previous choice lost");
                }
            }
            Path newer = add(root, ".work-456");
            Files.writeString(newer, "update");
            Path broken = Files.writeString(tmp.resolve("not-a-directory"), "unwritable selection");
            try {
                GpuDriverStore.install(root.toFile(), broken.toFile(), newer.getParent().toFile(), "Turnip-A");
                throw new AssertionError("selection should fail");
            } catch (IOException expected) {
                if (!Files.readString(root.resolve("Turnip-A/vulkan.so")).equals("fixture"))
                    throw new AssertionError("a failed update replaced the working driver");
            }
            File backup = GpuDriverStore.install(root.toFile(), external.toFile(), newer.getParent().toFile(), "Turnip-A");
            if (!Files.readString(root.resolve("Turnip-A/vulkan.so")).equals("update")
                    || !Files.readString(backup.toPath().resolve("vulkan.so")).equals("fixture"))
                throw new AssertionError("replacement did not preserve old binary until selection");
            System.out.println("GPU driver store: valid entries, A/B/A, invalid selection, update and rollback passed");
        } finally {
            try (var tree = Files.walk(tmp)) {
                for (Path path : tree.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
