// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 S2Arm contributors
package org.s2arm.android;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 与 direct_session.c 共用 selected.txt 的单行格式，切换只影响下次冷启动。 */
final class GpuDriverStore {
    private static final Pattern LIBRARY = Pattern.compile("\"libraryName\"\\s*:\\s*\"([^\"\\\\/]+)\"");

    private GpuDriverStore() { }

    static String libraryName(File driver) {
        File meta = new File(driver, "meta.json");
        if (!meta.isFile() || meta.length() > 1 << 16 || Files.isSymbolicLink(meta.toPath())) return null;
        try {
            byte[] raw = Files.readAllBytes(meta.toPath());
            if (raw.length > 1 << 16) return null;
            Matcher matcher = LIBRARY.matcher(new String(raw, StandardCharsets.UTF_8));
            return matcher.find() ? matcher.group(1) : null;
        } catch (IOException unreadable) {
            return null;
        }
    }

    private static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}");
    }

    private static boolean usable(File drivers, String name) {
        if (!validName(name)) return false;
        File driver = new File(drivers, name);
        if (!driver.isDirectory() || Files.isSymbolicLink(driver.toPath())) return false;
        String lib = libraryName(driver);
        if (lib == null) return false;
        File binary = new File(driver, lib);
        return binary.isFile() && !Files.isSymbolicLink(binary.toPath());
    }

    static List<String> installed(File drivers) {
        List<String> names = new ArrayList<>();
        String[] entries = drivers.list();
        if (entries != null) for (String name : entries) {
            if (!name.matches(".*\\.old--?[0-9]+") && usable(drivers, name)) names.add(name);
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    static synchronized void select(File drivers, File external, String name) throws IOException {
        if (!usable(drivers, name)) throw new IOException("driver is no longer installed");
        Files.createDirectories(external.toPath());
        Path tmp = Files.createTempFile(external.toPath(), ".selection-", ".tmp");
        try {
            Files.write(tmp, (name + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(tmp, new File(external, "selected.txt").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    /** 解压工作区就在同一私有目录下。选择文件在另一卷，写入失败时连同同名驱动一起回滚。 */
    static synchronized File install(File drivers, File external, File unpacked, String name) throws IOException {
        if (!validName(name)) throw new IOException("invalid driver name");
        File target = new File(drivers, name);
        File backup = new File(drivers, ".old-" + System.nanoTime());
        boolean replace = target.exists();
        if (replace) Files.move(target.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE);
        boolean installed = false;
        try {
            Files.move(unpacked.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            installed = true;
            select(drivers, external, name);
        } catch (IOException | RuntimeException error) {
            try {
                if (installed) Files.move(target.toPath(), unpacked.toPath(), StandardCopyOption.ATOMIC_MOVE);
                if (replace) Files.move(backup.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException restore) { error.addSuppressed(restore); }
            throw error;
        }
        return replace ? backup : null;
    }
}
