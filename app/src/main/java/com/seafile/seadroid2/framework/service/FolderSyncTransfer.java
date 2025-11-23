package com.seafile.seadroid2.framework.service;

import android.content.Context;
import android.text.TextUtils;

import com.blankj.utilcode.util.CollectionUtils;
import com.blankj.utilcode.util.NetworkUtils;
import com.seafile.seadroid2.R;
import com.seafile.seadroid2.SeafException;
import com.seafile.seadroid2.account.Account;
import com.seafile.seadroid2.account.SupportAccountManager;
import com.seafile.seadroid2.enums.FeatureDataSource;
import com.seafile.seadroid2.framework.datastore.DataManager;
import com.seafile.seadroid2.framework.datastore.sp_livedata.FolderSyncSharePreferenceHelper;
import com.seafile.seadroid2.framework.util.SafeLogs;
import com.seafile.seadroid2.framework.util.Toasts;
import com.seafile.seadroid2.framework.worker.GlobalTransferCacheList;
import com.seafile.seadroid2.framework.worker.TransferEvent;
import com.seafile.seadroid2.framework.worker.queue.TransferModel;
import com.seafile.seadroid2.ui.folder_backup.RepoConfig;

import java.io.File;
import java.util.List;

/**
 * Unified transfer handler for folder sync (both upload and download)
 */
public class FolderSyncTransfer extends ParentEventTransfer {
    private final String TAG = "FolderSyncTransfer";
    
    private final ParentEventDownloader downloader;
    private final ParentEventUploader uploader;

    public FolderSyncTransfer(Context context, ITransferNotification iTransferNotificationDispatcher) {
        super(context, iTransferNotificationDispatcher);
        
        // Create inner downloader with custom transfer logic
        this.downloader = new ParentEventDownloader(context, iTransferNotificationDispatcher) {
            @Override
            public FeatureDataSource getFeatureDataSource() {
                return FeatureDataSource.FOLDER_SYNC;
            }
            
            @Override
            public void transfer(Account account, TransferModel transferModel) throws SeafException {
                // Custom download logic: save to sync folder instead of cache
                String originalFullPath = transferModel.full_path;
                String originalTargetPath = transferModel.target_path;
                
                try {
                    // Create destination directory
                    File destFile = new File(originalTargetPath);
                    File destDir = destFile.getParentFile();
                    if (destDir != null && !destDir.exists()) {
                        destDir.mkdirs();
                    }
                    
                    // Download to cache
                    super.transfer(account, transferModel);
                    
                    // Copy from cache to sync folder
                    File cacheFile = DataManager.getLocalFileCachePath(account, transferModel.repo_id, 
                        transferModel.repo_name, originalFullPath);
                    
                    if (cacheFile.exists()) {
                        try {
                            java.nio.file.Path cachePath = cacheFile.toPath();
                            java.nio.file.Path destPath = destFile.toPath();
                            java.nio.file.Files.copy(cachePath, destPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            java.nio.file.Files.delete(cachePath);
                            SafeLogs.d(TAG, "Copied file from cache to sync folder: " + originalTargetPath);
                            
                            FolderSyncSharePreferenceHelper.writeLastSyncTimeForPath(originalTargetPath);
                        } catch (java.io.IOException e) {
                            SafeLogs.e(TAG, "Failed to copy file: " + e.getMessage());
                            throw SeafException.NETWORK_EXCEPTION;
                        }
                    } else {
                        SafeLogs.e(TAG, "Cache file does not exist: " + cacheFile.getAbsolutePath());
                    }
                } finally {
                    transferModel.full_path = originalFullPath;
                    transferModel.target_path = originalTargetPath;
                }
            }
        };
        
        // Create inner uploader
        this.uploader = new ParentEventUploader(context, iTransferNotificationDispatcher) {
            @Override
            public FeatureDataSource getFeatureDataSource() {
                return FeatureDataSource.FOLDER_SYNC;
            }
        };
    }

    public SeafException download() {
        SafeLogs.d(TAG, "download()", "start folder sync download");
        
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_TRANSFER_TASK_START);

        Account account = SupportAccountManager.getInstance().getCurrentAccount();
        if (account == null) {
            return returnSuccess();
        }

        int totalPendingCount = GlobalTransferCacheList.FOLDER_SYNC_DOWNLOAD_QUEUE.getPendingCount();
        if (totalPendingCount <= 0) {
            SafeLogs.d(TAG, "download()", "download list is empty.");
            return returnSuccess();
        }

        SafeLogs.d(TAG, "download()", "pending count: " + totalPendingCount);

        String tip = getContext().getResources().getQuantityString(R.plurals.transfer_download_started, totalPendingCount, totalPendingCount);
        Toasts.show(tip);

        SeafException resultSeafException = SeafException.SUCCESS;
        while (true) {
            TransferModel transferModel = GlobalTransferCacheList.FOLDER_SYNC_DOWNLOAD_QUEUE.pick();
            if (transferModel == null) {
                break;
            }

            try {
                downloader.transfer(account, transferModel);
            } catch (SeafException seafException) {
                SafeLogs.e(TAG, "An exception occurred during folder sync download");
                downloader.notifyError(seafException);
                resultSeafException = seafException;
            }
        }

        sendCompleteEvent(FeatureDataSource.FOLDER_SYNC, null, totalPendingCount);
        SafeLogs.d(TAG, "download()", "folder sync download complete");
        return resultSeafException;
    }

    public SeafException upload() {
        SafeLogs.d(TAG, "upload()", "start folder sync upload");
        
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_TRANSFER_TASK_START);

        Account account = SupportAccountManager.getInstance().getCurrentAccount();
        if (account == null) {
            SafeLogs.d(TAG, "upload()", "account is null");
            return returnSuccess();
        }

        boolean isTurnOn = FolderSyncSharePreferenceHelper.readSyncSwitch();
        if (!isTurnOn) {
            SafeLogs.d(TAG, "upload()", "folder sync switch is off");
            return returnSuccess();
        }

        List<String> syncPaths = FolderSyncSharePreferenceHelper.readSyncPathsAsList();
        if (CollectionUtils.isEmpty(syncPaths)) {
            SafeLogs.d(TAG, "upload()", "sync paths is empty");
            return returnSuccess();
        }

        RepoConfig repoConfig = FolderSyncSharePreferenceHelper.readRepoConfig();
        if (repoConfig == null) {
            SafeLogs.d(TAG, "upload()", "repo config is null");
            return returnSuccess();
        }

        if (!NetworkUtils.isConnected()) {
            SafeLogs.d(TAG, "upload()", "network is not connected");
            return returnSuccess();
        }

        boolean isAllowDataPlan = FolderSyncSharePreferenceHelper.readDataPlanAllowed();
        if (!isAllowDataPlan && NetworkUtils.isMobileData()) {
            SafeLogs.d(TAG, "upload()", "data plan is not allowed");
            return returnSuccess();
        }

        int totalPendingCount = GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.getPendingCount();
        if (totalPendingCount <= 0) {
            SafeLogs.d(TAG, "upload()", "upload list is empty.");
            return returnSuccess();
        }

        SafeLogs.d(TAG, "upload()", "pending count: " + totalPendingCount);

        String tip = getContext().getResources().getQuantityString(R.plurals.transfer_upload_started, totalPendingCount, totalPendingCount);
        Toasts.show(tip);

        SeafException resultSeafException = SeafException.SUCCESS;
        while (true) {
            TransferModel transferModel = GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.pick();
            if (transferModel == null) {
                break;
            }

            try {
                uploader.transfer(account, transferModel);
            } catch (SeafException seafException) {
                SafeLogs.e(TAG, "An exception occurred during folder sync upload");
                uploader.notifyError(seafException);
                resultSeafException = seafException;
            }
        }

        sendCompleteEvent(FeatureDataSource.FOLDER_SYNC, null, totalPendingCount);
        SafeLogs.d(TAG, "upload()", "folder sync upload complete");
        return resultSeafException;
    }

    public void stopDownload() {
        SafeLogs.d(TAG, "stopDownload()");
        GlobalTransferCacheList.FOLDER_SYNC_DOWNLOAD_QUEUE.clear();
        downloader.stopThis();
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_TRANSFER_TASK_CANCELLED);
    }

    public void stopUpload() {
        SafeLogs.d(TAG, "stopUpload()");
        GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.clear();
        uploader.stopThis();
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_TRANSFER_TASK_CANCELLED);
    }

    public void stopDownloadById(String modelId) {
        SafeLogs.d(TAG, "stopDownloadById()", modelId);
        TransferModel transferModel = downloader.getCurrentTransferringModel();
        if (transferModel == null || !TextUtils.equals(modelId, transferModel.getId())) {
            GlobalTransferCacheList.FOLDER_SYNC_DOWNLOAD_QUEUE.remove(modelId);
        } else {
            downloader.stopThis();
        }
    }

    public void stopUploadById(String modelId) {
        SafeLogs.d(TAG, "stopUploadById()", modelId);
        TransferModel transferModel = uploader.getCurrentTransferringModel();
        if (transferModel == null || !TextUtils.equals(modelId, transferModel.getId())) {
            GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.remove(modelId);
        } else {
            uploader.stopThis();
        }
    }

    protected SeafException returnSuccess() {
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_TRANSFER_TASK_COMPLETE);
        return SeafException.SUCCESS;
    }
}
