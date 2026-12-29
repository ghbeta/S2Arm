// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 S2Arm contributors
package org.s2arm.android;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;

/** 仅移动本包管理的两件套镜像。版本目录、可执行文件和存档留在应用私有目录。 */
final class ImageTransfer {
    /** 两个参数都是 GameMedia 当前枚举到的 games 目录。返回 false 表示切换成功，原卷上的副本未能删除。 */
    static boolean move(File library, String titleId, File from, File to, GameInstall.Progress progress)
            throws IOException, BootContract.BadGame {
        try (GameStorage lease = GameStorage.acquireIn(library, titleId)) {
            File game = new File(library, titleId);
            File source = image(from, titleId), target = image(to, titleId);
            if (!source.equals(GameInstall.installedImage(game)) || source.equals(target)
                    || !Files.isRegularFile(source.toPath(), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("game image location changed");
            BootContract.Game before = BootContract.open(game);
            File revision = new File(game, before.revisionDir);
            File folder = target.getParentFile();
            Files.createDirectories(folder.toPath());
            if (target.exists() && Files.isSameFile(source.toPath(), target.toPath()))
                throw new IOException("source and destination are the same file");

            // 同款锁内重试可回收进程中断留下的临时文件，避免再多占一份大镜像的空间。
            Path tmp = new File(folder, ".game.img.moving").toPath();
            Files.deleteIfExists(tmp);
            long size = source.length(), modified = source.lastModified();
            byte[] buffer = new byte[1 << 20];
            try {
                byte[] original;
                Files.createFile(tmp);
                try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                    original = stream(source, out, buffer, size, progress);
                    out.getFD().sync();
                }
                if (!MessageDigest.isEqual(original, stream(tmp.toFile(), null, buffer, size, progress))
                        || source.length() != size || source.lastModified() != modified)
                    throw new IOException("game image changed during copy");
                Files.move(tmp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
            try {
                GameInstall.replaceImageLink(game, revision, target);
                BootContract.open(game);
                if (!target.equals(GameInstall.installedImage(game))) throw new IOException("image link did not switch");
            } catch (IOException | BootContract.BadGame | RuntimeException failure) {
                try { GameInstall.replaceImageLink(game, revision, source); }
                catch (IOException restore) { failure.addSuppressed(restore); }
                throw failure;
            }
            return source.length() == size && source.lastModified() == modified && source.delete();
        }
    }

    private static File image(File games, String titleId) throws IOException {
        File dir = new File(games, titleId);
        if (Files.isSymbolicLink(games.toPath()) || Files.isSymbolicLink(dir.toPath()))
            throw new IOException("unexpected media directory link");
        return new File(dir, BootContract.IMAGE);
    }

    private static byte[] stream(File file, FileOutputStream copy, byte[] buffer, long size,
                                 GameInstall.Progress progress) throws IOException {
        MessageDigest sha = GamePack.digest();
        long done = 0;
        try (FileInputStream in = new FileInputStream(file)) {
            for (int n; (n = in.read(buffer)) != -1; ) {
                if (n == 0 || done + n > size) throw new IOException("invalid image length");
                if (copy != null) copy.write(buffer, 0, n);
                sha.update(buffer, 0, n);
                done += n;
                if (progress != null) progress.update(copy == null ? size + done : done, 2 * size);
            }
        }
        if (done != size) throw new IOException("incomplete image");
        return sha.digest();
    }
}
