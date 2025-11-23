package com.seafile.seadroid2.ui.folder_sync;

import static com.seafile.seadroid2.ui.folder_sync.FolderSyncConfigActivity.SYNC_SELECT_PATHS;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.blankj.utilcode.util.CollectionUtils;
import com.chad.library.adapter4.QuickAdapterHelper;
import com.seafile.seadroid2.R;
import com.seafile.seadroid2.framework.datastore.sp_livedata.FolderSyncSharePreferenceHelper;
import com.seafile.seadroid2.ui.base.BaseActivity;
import com.seafile.seadroid2.ui.bottomsheetmenu.BottomSheetHelper;
import com.seafile.seadroid2.ui.bottomsheetmenu.BottomSheetMenuFragment;
import com.seafile.seadroid2.ui.settings.TabSettings2Fragment;

import java.util.ArrayList;
import java.util.List;

public class FolderSyncSelectedPathActivity extends BaseActivity {
    private RecyclerView mRecyclerView;
    private FolderSyncSelectedPathAdapter mAdapter;
    private QuickAdapterHelper helper;
    private List<String> initSyncSelectPaths;

    private ActivityResultLauncher<Intent> folderSyncConfigLauncher;

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putStringArrayList("initSyncSelectPaths", new ArrayList<>(initSyncSelectPaths));
        outState.putStringArrayList("itemPaths", new ArrayList<>(mAdapter.getItems()));
    }

    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.folder_sync_selected_path_activity);

        applyEdgeToEdge(findViewById(R.id.root_layout));
        registerFolderSyncConfigLauncher();
        initOnBackPressedDispatcher();

        findViewById(R.id.add_sync_folder).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(FolderSyncSelectedPathActivity.this, FolderSyncConfigActivity.class);
                folderSyncConfigLauncher.launch(intent);
            }
        });

        Toolbar toolbar = getActionBarToolbar();
        if (toolbar != null) {
            toolbar.setNavigationOnClickListener(v -> {
                setFinishPage();
            });
        }
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.settings_folder_sync_select_title);
        }

        mRecyclerView = findViewById(R.id.lv_search);
        mRecyclerView.setLayoutManager(new LinearLayoutManager(this, RecyclerView.VERTICAL, false));

        initAdapter();

        List<String> items;
        if (savedInstanceState != null) {
            initSyncSelectPaths = savedInstanceState.getStringArrayList("initSyncSelectPaths");
            items = savedInstanceState.getStringArrayList("itemPaths");
            mAdapter.submitList(items);
        } else {
            initSyncSelectPaths = FolderSyncSharePreferenceHelper.readSyncPathsAsList();
            items = new ArrayList<>(initSyncSelectPaths);// note that: new ArrayList
        }

        if (initSyncSelectPaths == null) {
            initSyncSelectPaths = new ArrayList<>();
        }
        mAdapter.submitList(items);

    }

    private void registerFolderSyncConfigLauncher() {

        folderSyncConfigLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), new ActivityResultCallback<ActivityResult>() {
            @Override
            public void onActivityResult(ActivityResult o) {
                if (o.getResultCode() != Activity.RESULT_OK) {
                    return;
                }

                Intent data = o.getData();
                if (data == null) {
                    return;
                }

                ArrayList<String> selectedPaths = data.getStringArrayListExtra(SYNC_SELECT_PATHS);
                if (CollectionUtils.isEmpty(selectedPaths)) {
                    return;
                }

                List<String> items = mAdapter.getItems();
                for (String selectedPath : selectedPaths) {
                    if (!items.contains(selectedPath)) {
                        items.add(selectedPath);
                    }
                }

                mAdapter.submitList(items);
            }
        });
    }

    private void initAdapter() {
        mAdapter = new FolderSyncSelectedPathAdapter();
        mAdapter.setStateViewEnable(false);
        mAdapter.setOnItemClickListener((baseQuickAdapter, view, i) -> showBottomDialog(mAdapter.getItems().get(i)));
        mAdapter.addOnItemChildClickListener(R.id.more, (baseQuickAdapter, view, i) -> showRepoBottomSheet(i));

        helper = new QuickAdapterHelper.Builder(mAdapter).build();
        mRecyclerView.setAdapter(helper.getAdapter());
    }

    private void showRepoBottomSheet(int position) {
        BottomSheetHelper.showSheet(this, R.menu.folder_backup_bottom_sheet_delete, menuItem -> {
            if (menuItem.getItemId() == R.id.delete) {
                deletePath(position);
            }
        });
    }

    private void deletePath(int position) {
        //clear last sync time
        String path = mAdapter.getItems().get(position);
        FolderSyncSharePreferenceHelper.clearLastSyncTimeForPath(path);

        mAdapter.removeAt(position);
    }

    private void showBottomDialog(String text) {
        new BottomSheetMenuFragment.Builder(this)
                .setTitle(text)
                .setCancelable(true)
                .show(getSupportFragmentManager());
    }

    private void initOnBackPressedDispatcher() {
        getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                setFinishPage();
            }
        });
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private boolean isSettingsChanged() {
        if (mAdapter.getItems().isEmpty()) {
            return true;
        }

        List<String> selectedFolderPaths = mAdapter.getItems();
        return !selectedFolderPaths.equals(initSyncSelectPaths);
    }

    public void setFinishPage() {
        Intent intent = new Intent();
        intent.putExtra(TabSettings2Fragment.FB_SELECT_TYPE, "sync_folder");

        if (isSettingsChanged()) {
            List<String> selectedFolderPaths = mAdapter.getItems();
            if (CollectionUtils.isEmpty(selectedFolderPaths)) {
                intent.putStringArrayListExtra(SYNC_SELECT_PATHS, new ArrayList<>());
            } else {
                intent.putStringArrayListExtra(SYNC_SELECT_PATHS, (ArrayList<String>) selectedFolderPaths);
            }
            setResult(RESULT_OK, intent);
        } else {
            setResult(RESULT_CANCELED, intent);
        }
        finish();
    }

}
