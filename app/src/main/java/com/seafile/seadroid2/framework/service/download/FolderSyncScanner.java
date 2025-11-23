package com.seafile.seadroid2.framework.service.download;

import android.content.Context;

import com.blankj.utilcode.util.CollectionUtils;
import com.blankj.utilcode.util.NetworkUtils;
import com.seafile.seadroid2.SeafException;
import com.seafile.seadroid2.account.Account;
import com.seafile.seadroid2.account.SupportAccountManager;
import com.seafile.seadroid2.enums.FeatureDataSource;
import com.seafile.seadroid2.enums.SaveTo;
import com.seafile.seadroid2.framework.datastore.sp_livedata.FolderSyncSharePreferenceHelper;
import com.seafile.seadroid2.framework.http.HttpIO;
import com.seafile.seadroid2.framework.model.repo.DirentWrapperModel;
import com.seafile.seadroid2.framework.db.entities.DirentModel;
import com.seafile.seadroid2.framework.service.ITransferNotification;
import com.seafile.seadroid2.framework.service.ParentEventTransfer;
import com.seafile.seadroid2.framework.util.SafeLogs;
import com.seafile.seadroid2.framework.util.Utils;
import com.seafile.seadroid2.framework.worker.GlobalTransferCacheList;
import com.seafile.seadroid2.framework.worker.TransferEvent;
import com.seafile.seadroid2.framework.worker.queue.TransferModel;
import com.seafile.seadroid2.ui.folder_backup.RepoConfig;
import com.seafile.seadroid2.ui.repo.RepoService;

import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.IOException;
import java.util.List;

import retrofit2.Call;
import retrofit2.Response;

public class FolderSyncScanner extends ParentEventTransfer {
    private final String TAG = "Folder-Sync-Scanner";

    public FolderSyncScanner(Context context, ITransferNotification iTransferNotificationDispatcher) {
        super(context, iTransferNotificationDispatcher);
    }

    protected SeafException returnSuccess() {
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_SCAN_COMPLETE);
        return SeafException.SUCCESS;
    }

    public SeafException scan() {
        SafeLogs.d(TAG, "Folder sync scanner starting");

        Account account = SupportAccountManager.getInstance().getCurrentAccount();
        if (account == null) {
            SafeLogs.d(TAG, "Account is null");
            return returnSuccess();
        }

        boolean isTurnOn = FolderSyncSharePreferenceHelper.readSyncSwitch();
        if (!isTurnOn) {
            SafeLogs.d(TAG, "Folder sync switch is off");
            return returnSuccess();
        }

        RepoConfig repoConfig = FolderSyncSharePreferenceHelper.readRepoConfig();
        if (repoConfig == null || StringUtils.isEmpty(repoConfig.getRepoId())) {
            SafeLogs.d(TAG, "Repo is not selected");
            return returnSuccess();
        }

        List<String> syncPaths = FolderSyncSharePreferenceHelper.readSyncPathsAsList();
        if (CollectionUtils.isEmpty(syncPaths)) {
            SafeLogs.d(TAG, "No sync folders selected");
            return returnSuccess();
        }

        if (!NetworkUtils.isConnected()) {
            SafeLogs.d(TAG, "Network is not connected");
            return returnSuccess();
        }

        boolean isAllowDataPlan = FolderSyncSharePreferenceHelper.readDataPlanAllowed();
        if (!isAllowDataPlan && NetworkUtils.isMobileData()) {
            SafeLogs.d(TAG, "Mobile data not allowed");
            return returnSuccess();
        }

        //send scanning event
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_SCANNING);

        SafeLogs.d(TAG, "About to scan server directory");
        
        // Scan server directory and create download tasks
        try {
            scanServerDirectory(account, repoConfig, syncPaths);
            SafeLogs.d(TAG, "scanServerDirectory completed successfully");
        } catch (Exception e) {
            SafeLogs.e(TAG, "Error scanning server: " + e.getMessage());
            e.printStackTrace();
            return returnSuccess();
        }

        int totalPendingCount = GlobalTransferCacheList.FOLDER_SYNC_DOWNLOAD_QUEUE.getPendingCount();
        SafeLogs.d(TAG, "Scan complete. Found " + totalPendingCount + " files to download");

        sendCompleteEvent(FeatureDataSource.FOLDER_SYNC, null, totalPendingCount);
        return SeafException.SUCCESS;
    }

    private void scanServerDirectory(Account account, RepoConfig repoConfig, List<String> localSyncPaths) throws IOException {
        String repoId = repoConfig.getRepoId();
        
        // For each local sync folder, scan the corresponding server path
        for (String localPath : localSyncPaths) {
            File localFolder = new File(localPath);
            if (!localFolder.exists() || !localFolder.isDirectory()) {
                SafeLogs.d(TAG, "Local folder does not exist: " + localPath);
                continue;
            }

            // Use folder name as server path (simple mapping)
            String serverPath = "/" + localFolder.getName();
            
            SafeLogs.d(TAG, "Scanning server path: " + serverPath);
            scanServerPath(account, repoId, serverPath, localPath);
        }
    }

    private void scanServerPath(Account account, String repoId, String serverPath, String localBasePath) throws IOException {
        // Get directory contents from server
        Call<DirentWrapperModel> call = HttpIO.getCurrentInstance().execute(RepoService.class)
                .getDirentsSync(repoId, serverPath);

        Response<DirentWrapperModel> response = call.execute();
        
        if (!response.isSuccessful() || response.body() == null) {
            SafeLogs.d(TAG, "Failed to get server directory: " + serverPath);
            return;
        }

        DirentWrapperModel wrapper = response.body();
        List<DirentModel> serverDirents = wrapper.dirent_list;
        
        if (CollectionUtils.isEmpty(serverDirents)) {
            return;
        }

        FolderSyncSharePreferenceHelper.ConflictStrategy strategy = 
            FolderSyncSharePreferenceHelper.readConflictStrategy();

        for (DirentModel serverDirent : serverDirents) {
            if ("dir".equals(serverDirent.type)) {
                // Recursively scan subdirectories
                String subServerPath = Utils.pathJoin(serverPath, serverDirent.name);
                String subLocalPath = Utils.pathJoin(localBasePath, serverDirent.name);
                
                File subLocalDir = new File(subLocalPath);
                if (!subLocalDir.exists()) {
                    subLocalDir.mkdirs();
                }
                
                scanServerPath(account, repoId, subServerPath, subLocalPath);
            } else {
                // Check if file should be downloaded
                String localFilePath = Utils.pathJoin(localBasePath, serverDirent.name);
                File localFile = new File(localFilePath);
                
                boolean shouldDownload = false;
                
                if (!localFile.exists()) {
                    // File doesn't exist locally, download it
                    SafeLogs.d(TAG, "File does not exist locally, will download: " + serverDirent.name);
                    shouldDownload = true;
                } else {
                    // File exists, check conflict strategy
                    if (strategy == FolderSyncSharePreferenceHelper.ConflictStrategy.SERVER_WINS) {
                        SafeLogs.d(TAG, "SERVER_WINS strategy, will download: " + serverDirent.name);
                        shouldDownload = true;
                    } else if (strategy == FolderSyncSharePreferenceHelper.ConflictStrategy.NEWER_WINS) {
                        // Compare timestamps
                        long serverModTime = serverDirent.mtime * 1000; // Server time is in seconds
                        long localModTime = localFile.lastModified();
                        
                        SafeLogs.d(TAG, "Comparing timestamps for " + serverDirent.name + 
                            " - server: " + serverModTime + ", local: " + localModTime);
                        
                        if (serverModTime > localModTime) {
                            SafeLogs.d(TAG, "Server file is newer, will download: " + serverDirent.name);
                            shouldDownload = true;
                        } else {
                            SafeLogs.d(TAG, "Local file is up to date, skipping: " + serverDirent.name);
                        }
                    }
                }
                
                if (shouldDownload) {
                    createDownloadTask(account, repoId, serverPath, serverDirent, localFilePath);
                }
            }
        }
    }

    private void createDownloadTask(Account account, String repoId, String serverDirPath, 
                                    DirentModel serverDirent, String localFilePath) {
        TransferModel transferModel = new TransferModel();
        transferModel.related_account = account.getSignature();
        transferModel.repo_id = repoId;
        transferModel.repo_name = serverDirent.name;
        transferModel.file_name = serverDirent.name;
        transferModel.file_size = serverDirent.size;
        transferModel.setParentPath(serverDirPath);
        // For downloads: full_path = server path (for API), target_path = local path (for saving)
        transferModel.full_path = Utils.pathJoin(serverDirPath, serverDirent.name);
        transferModel.target_path = localFilePath;
        transferModel.data_source = FeatureDataSource.FOLDER_SYNC;
        transferModel.save_to = SaveTo.DB;
        transferModel.setId(transferModel.genStableId());

        // Add to download queue
        GlobalTransferCacheList.FOLDER_SYNC_DOWNLOAD_QUEUE.put(transferModel);
        
        SafeLogs.d(TAG, "Added download task: " + serverDirent.name);
    }
}
