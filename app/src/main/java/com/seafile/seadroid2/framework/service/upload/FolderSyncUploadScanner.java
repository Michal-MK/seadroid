package com.seafile.seadroid2.framework.service.upload;

import android.content.Context;

import com.blankj.utilcode.util.CollectionUtils;
import com.blankj.utilcode.util.NetworkUtils;
import com.seafile.seadroid2.SeafException;
import com.seafile.seadroid2.account.Account;
import com.seafile.seadroid2.account.SupportAccountManager;
import com.seafile.seadroid2.enums.FeatureDataSource;
import com.seafile.seadroid2.enums.SaveTo;
import com.seafile.seadroid2.framework.db.entities.DirentModel;
import com.seafile.seadroid2.framework.model.repo.DirentWrapperModel;
import com.seafile.seadroid2.framework.datastore.sp_livedata.FolderSyncSharePreferenceHelper;
import com.seafile.seadroid2.framework.http.HttpIO;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Response;

/**
 * Scans local directories and creates upload tasks for folder sync
 */
public class FolderSyncUploadScanner extends ParentEventTransfer {
    private final String TAG = "Folder-Sync-Upload-Scanner";

    public FolderSyncUploadScanner(Context context, ITransferNotification iTransferNotificationDispatcher) {
        super(context, iTransferNotificationDispatcher);
    }

    protected SeafException returnSuccess() {
        send(FeatureDataSource.FOLDER_SYNC, TransferEvent.EVENT_SCAN_COMPLETE);
        return SeafException.SUCCESS;
    }

    public SeafException scan() {
        SafeLogs.d(TAG, "Folder sync upload scanner starting");

        Account account = SupportAccountManager.getInstance().getCurrentAccount();
        if (account == null) {
            SafeLogs.d(TAG, "Account is null");
            return returnSuccess();
        }

        boolean isTurnedOn = FolderSyncSharePreferenceHelper.readSyncSwitch();
        if (!isTurnedOn) {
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

        // Clear sync upload queue before scanning
        GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.clear();
        
        // Scan local directories and create upload tasks
        try {
            scanLocalDirectory(account, repoConfig, syncPaths);
        } catch (Exception e) {
            SafeLogs.e(TAG, "Error scanning local folders: " + e.getMessage());
            return returnSuccess();
        }

        int totalPendingCount = GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.getPendingCount();
        SafeLogs.d(TAG, "Scan complete. Found " + totalPendingCount + " files to upload");

        sendCompleteEvent(FeatureDataSource.FOLDER_SYNC, null, totalPendingCount);
        return SeafException.SUCCESS;
    }

    private void scanLocalDirectory(Account account, RepoConfig repoConfig, List<String> localSyncPaths) throws IOException {
        String repoId = repoConfig.getRepoId();
        
        // For each local sync folder, scan for files to upload
        for (String localPath : localSyncPaths) {
            File localFolder = new File(localPath);
            if (!localFolder.exists() || !localFolder.isDirectory()) {
                SafeLogs.d(TAG, "Local folder does not exist: " + localPath);
                continue;
            }

            // Use folder name as server path (simple mapping)
            String serverPath = "/" + localFolder.getName();
            
            SafeLogs.d(TAG, "Scanning local path: " + localPath);
            scanLocalPath(account, repoId, repoConfig, localPath, localPath, serverPath);
        }
    }

    private void scanLocalPath(Account account, String repoId, RepoConfig repoConfig, 
                               String rootSyncPath, String localBasePath, String serverPath) throws IOException {
        File localFolder = new File(localBasePath);
        File[] localFiles = localFolder.listFiles();
        
        if (localFiles == null || localFiles.length == 0) {
            return;
        }

        // Get server directory contents to compare
        Map<String, DirentModel> serverFileMap = getServerFiles(repoId, serverPath);
        
        FolderSyncSharePreferenceHelper.ConflictStrategy strategy = 
            FolderSyncSharePreferenceHelper.readConflictStrategy();

        for (File localFile : localFiles) {
            if (localFile.isDirectory()) {
                // Recursively scan subdirectories
                String subServerPath = Utils.pathJoin(serverPath, localFile.getName());
                String subLocalPath = localFile.getAbsolutePath();
                
                scanLocalPath(account, repoId, repoConfig, rootSyncPath, subLocalPath, subServerPath);
            } else {
                // Check if file should be uploaded
                DirentModel serverFile = serverFileMap.get(localFile.getName());
                
                boolean shouldUpload = false;
                
                if (serverFile == null) {
                    // File doesn't exist on server, upload it
                    shouldUpload = true;
                } else {
                    // File exists on server, check conflict strategy
                    if (strategy == FolderSyncSharePreferenceHelper.ConflictStrategy.SERVER_WINS) {
                        // Server wins, don't upload
                        shouldUpload = false;
                    } else if (strategy == FolderSyncSharePreferenceHelper.ConflictStrategy.NEWER_WINS) {
                        // Compare timestamps
                        long serverModTime = serverFile.mtime * 1000; // Server time is in seconds
                        long localModTime = localFile.lastModified();
                        
                        if (localModTime > serverModTime) {
                            shouldUpload = true;
                        }
                    }
                }
                
                if (shouldUpload) {
                    addUploadTask(account, repoId, repoConfig, rootSyncPath, localFile, serverPath);
                }
            }
        }
    }

    private Map<String, DirentModel> getServerFiles(String repoId, String serverPath) {
        Map<String, DirentModel> fileMap = new HashMap<>();
        
        try {
            Call<DirentWrapperModel> call = HttpIO.getCurrentInstance().execute(RepoService.class)
                    .getDirentsSync(repoId, serverPath);

            Response<DirentWrapperModel> response = call.execute();
            
            if (response.isSuccessful() && response.body() != null) {
                DirentWrapperModel wrapper = response.body();
                List<DirentModel> serverDirents = wrapper.dirent_list;
                
                if (!CollectionUtils.isEmpty(serverDirents)) {
                    for (DirentModel dirent : serverDirents) {
                        if (!"dir".equals(dirent.type)) {
                            fileMap.put(dirent.name, dirent);
                        }
                    }
                }
            }
        } catch (IOException e) {
            SafeLogs.e(TAG, "Failed to get server directory: " + serverPath + ", error: " + e.getMessage());
            // Return empty map if server path doesn't exist yet (will upload all local files)
        }
        
        return fileMap;
    }

    private void addUploadTask(Account account, String repoId, RepoConfig repoConfig,
                               String rootSyncPath, File localFile, String serverParentPath) {
        // Use TransferModel.convert to create the model with proper path handling
        // Pass the root sync folder path so convert() can calculate relative paths correctly
        TransferModel model = TransferModel.convert(localFile, rootSyncPath);
        model.repo_id = repoId;
        model.repo_name = repoConfig.getRepoName();
        model.related_account = account.getSignature();
        model.data_source = FeatureDataSource.FOLDER_SYNC;
        model.save_to = SaveTo.DB;
        model.setId(model.genStableId());
        
        GlobalTransferCacheList.FOLDER_SYNC_UPLOAD_QUEUE.put(model);
        
        SafeLogs.d(TAG, "Added upload task: " + localFile.getName() + " to " + serverParentPath);
    }
}
