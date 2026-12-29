// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 S2Arm contributors
package org.s2arm.android;

import android.content.Context;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 一次扫描只使用同一份卷列表。偏好只决定新导入的位置，已安装游戏的位置由各自的私有链接决定。 */
final class GameMedia {
    private static final String PREFS = "game_media", KEY = "volume", PRIMARY = "primary";

    static final class Volume {
        final File root;
        final String id;
        final StorageVolume storage;

        Volume(File root, int index, StorageVolume storage) {
            this.root = root;
            this.storage = storage;
            boolean primary = storage != null ? storage.isPrimary() : index == 0;
            String uuid = storage == null ? null : storage.getUuid();
            // 有的 ROM 不提供卷 UUID。路径变化后需要重选，不能让换进来的另一张卡按数组下标接手。
            id = primary ? PRIMARY : uuid != null && !uuid.isEmpty() ? uuid : "path:" + root.getAbsolutePath();
        }

        void select(Context context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).apply();
        }

        boolean primary() { return PRIMARY.equals(id); }

        String label(Context context) {
            if (primary()) return context.getString(R.string.media_internal);
            return storage == null ? root.getPath() : storage.getDescription(context) + " · " + id;
        }

        File games() { return new File(root, "games"); }
    }

    final List<Volume> volumes = new ArrayList<>();
    final Volume selected;

    @SuppressWarnings("deprecation")  // 两件套沿用 USB 和文件管理器可见的 Android/media/<包名> 目录
    GameMedia(Context context) {
        String wanted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, PRIMARY);
        File[] roots = context.getExternalMediaDirs();
        StorageManager manager = context.getSystemService(StorageManager.class);
        Volume match = null;
        if (roots != null) for (int i = 0; i < roots.length; i++) {
            File root = roots[i];
            if (root == null) continue;
            Volume volume = new Volume(root, i, manager == null ? null : manager.getStorageVolume(root));
            volumes.add(volume);
            if (volume.id.equals(wanted)) match = volume;
        }
        selected = match;
    }

    /** 绝不把链接里的任意路径交给卸载逻辑。只准匹配本包在已挂载卷上管理的镜像。 */
    File gamesFor(File image, String titleId) {
        if (image != null) for (Volume volume : volumes) {
            File games = volume.games();
            if (new File(new File(games, titleId), BootContract.IMAGE).equals(image)) return games;
        }
        return null;
    }

    File root() { return selected == null ? null : selected.root; }

    List<File> roots() {
        List<File> result = new ArrayList<>();
        for (Volume volume : volumes) result.add(volume.root);
        return result;
    }
}
