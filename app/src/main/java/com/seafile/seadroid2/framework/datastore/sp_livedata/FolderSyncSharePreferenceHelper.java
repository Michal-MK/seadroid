package com.seafile.seadroid2.framework.datastore.sp_livedata;

import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.blankj.utilcode.util.CollectionUtils;
import com.blankj.utilcode.util.EncryptUtils;
import com.blankj.utilcode.util.GsonUtils;
import com.google.gson.reflect.TypeToken;
import com.seafile.seadroid2.framework.datastore.sp.SettingsManager;
import com.seafile.seadroid2.preferences.Settings;
import com.seafile.seadroid2.enums.NetworkMode;
import com.seafile.seadroid2.ui.folder_backup.RepoConfig;

import java.lang.reflect.Type;
import java.util.List;

public class FolderSyncSharePreferenceHelper {
    
    public enum ConflictStrategy {
        SERVER_WINS,      // Always prefer server version
        NEWER_WINS        // Use newer file based on timestamp
    }
    
    public static boolean isFolderSyncEnabled() {
        boolean isEnabled = FolderSyncSharePreferenceHelper.readSyncSwitch();
        RepoConfig repoConfig = FolderSyncSharePreferenceHelper.readRepoConfig();
        List<String> pathList = FolderSyncSharePreferenceHelper.readSyncPathsAsList();

        return (isEnabled && !CollectionUtils.isEmpty(pathList) && repoConfig != null);
    }

    public static void writeSyncSwitch(boolean isChecked) {
        if (Settings.FOLDER_SYNC_SWITCH == null) {
            return;
        }
        Settings.FOLDER_SYNC_SWITCH.putValue(isChecked);
    }

    public static boolean readSyncSwitch() {
        if (Settings.FOLDER_SYNC_SWITCH == null) {
            return false;
        }
        return Settings.FOLDER_SYNC_SWITCH.queryValue();
    }

    public static void writeNetworkMode(NetworkMode network) {
        if (Settings.FOLDER_SYNC_NETWORK_MODE == null) {
            return;
        }
        Settings.FOLDER_SYNC_NETWORK_MODE.putValue(network);
    }

    public static boolean readDataPlanAllowed() {
        if (Settings.FOLDER_SYNC_NETWORK_MODE == null) {
            return false;
        }

        NetworkMode n = Settings.FOLDER_SYNC_NETWORK_MODE.queryValue();
        return NetworkMode.WIFI_AND_MOBILE == n;
    }

    public static void writeRepoConfig(RepoConfig repoConfig) {
        if (Settings.FOLDER_SYNC_SELECTED_REPO == null) {
            return;
        }

        if (repoConfig == null) {
            Settings.FOLDER_SYNC_SELECTED_REPO.remove();
        } else {
            String confStr = GsonUtils.toJson(repoConfig);
            Settings.FOLDER_SYNC_SELECTED_REPO.putValue(confStr);
        }
    }

    @Nullable
    public static RepoConfig readRepoConfig() {
        if (Settings.FOLDER_SYNC_SELECTED_REPO == null) {
            return null;
        }

        String confStr = Settings.FOLDER_SYNC_SELECTED_REPO.queryValue();
        if (TextUtils.isEmpty(confStr)) {
            return null;
        }

        return GsonUtils.fromJson(confStr, RepoConfig.class);
    }

    public static void writeSyncPathsAsString(List<String> paths) {
        if (Settings.FOLDER_SYNC_SELECTED_FOLDERS == null) {
            return;
        }

        if (CollectionUtils.isEmpty(paths)) {
            Settings.FOLDER_SYNC_SELECTED_FOLDERS.remove();
        } else {
            String confStr = GsonUtils.toJson(paths);
            Settings.FOLDER_SYNC_SELECTED_FOLDERS.putValue(confStr);
        }
    }

    @NonNull
    public static List<String> readSyncPathsAsList() {
        if (Settings.FOLDER_SYNC_SELECTED_FOLDERS == null) {
            return CollectionUtils.newArrayList();
        }

        String confStr = Settings.FOLDER_SYNC_SELECTED_FOLDERS.queryValue();
        if (TextUtils.isEmpty(confStr) || "[]".equals(confStr) || "null".equals(confStr) || "\"\"".equals(confStr) || "\"null\"".equals(confStr) || "{}".equals(confStr)) {
            return CollectionUtils.newArrayList();
        }

        Type listType = new TypeToken<List<String>>() {
        }.getType();

        List<String> list = GsonUtils.fromJson(confStr, listType);
        return CollectionUtils.isEmpty(list) ? CollectionUtils.newArrayList() : list;
    }

    public static void writeLastSyncTimeForPath(String absPath) {
        SharedPreferences sp = Settings.getCurrentAccountSharedPreferences();
        if (sp == null) {
            return;
        }

        String k = SettingsManager.FOLDER_SYNC_LAST_TIME_PREFIX + EncryptUtils.encryptMD5ToString(absPath);
        sp.edit().putLong(k, System.currentTimeMillis()).apply();
    }

    public static void clearLastSyncTimeForPath(String absPath) {
        SharedPreferences sp = Settings.getCurrentAccountSharedPreferences();
        if (sp == null) {
            return;
        }

        String k = SettingsManager.FOLDER_SYNC_LAST_TIME_PREFIX + EncryptUtils.encryptMD5ToString(absPath);
        sp.edit().remove(k).apply();
    }

    public static void writeSkipHiddenFiles(boolean isSkip) {
        SharedPreferences sp = Settings.getCurrentAccountSharedPreferences();
        if (sp == null) {
            return;
        }

        sp.edit().putBoolean(SettingsManager.FOLDER_SYNC_SKIP_HIDDEN_FILES, isSkip).apply();
    }

    public static void writeConflictStrategy(ConflictStrategy strategy) {
        SharedPreferences sp = Settings.getCurrentAccountSharedPreferences();
        if (sp == null) {
            return;
        }

        sp.edit().putString(SettingsManager.FOLDER_SYNC_CONFLICT_STRATEGY, strategy.name()).apply();
    }

    public static ConflictStrategy readConflictStrategy() {
        SharedPreferences sp = Settings.getCurrentAccountSharedPreferences();
        if (sp == null) {
            return ConflictStrategy.SERVER_WINS;
        }

        String strategyStr = sp.getString(SettingsManager.FOLDER_SYNC_CONFLICT_STRATEGY, ConflictStrategy.SERVER_WINS.name());
        try {
            return ConflictStrategy.valueOf(strategyStr);
        } catch (IllegalArgumentException e) {
            return ConflictStrategy.SERVER_WINS;
        }
    }
}
