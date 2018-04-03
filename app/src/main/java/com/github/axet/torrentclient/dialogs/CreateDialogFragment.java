package com.github.axet.torrentclient.dialogs;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.Bundle;
import android.support.annotation.Nullable;
import android.support.v7.app.AlertDialog;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;

import com.github.axet.torrentclient.R;
import com.github.axet.torrentclient.app.Storage;

import java.io.File;

public class CreateDialogFragment extends AddDialogFragment {

    public static class Result extends AddDialogFragment.Result {
    }

    public CreateDialogFragment() {
        result = new Result();
    }

    @Override
    public View createView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View v = super.createView(inflater, container, savedInstanceState);

        browse.setVisibility(View.GONE);

//        ImageButton check = (ImageButton) v.findViewById(R.id.torrent_add_check);
//        check.setVisibility(View.GONE);

        return v;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long t = getArguments().getLong("torrent");
        Uri path = Uri.parse(getArguments().getString("path"));
        Storage.Torrent tt = new Storage.Torrent(getContext(), t, path, true);
        if (!tt.completed() && !tt.isChecking()) {
            String s = tt.path.getScheme();
            if (s.equals(ContentResolver.SCHEME_FILE)) {
                File f = new File(tt.path.getPath());
                if (f.exists()) {
                    tt.check();
                }
            }
        }
    }

    void builder(AlertDialog.Builder b) {
        b.setTitle(getContext().getString(R.string.create_torrent));
    }

    @Override
    public void updateView(View view) {
        final CheckBox check = (CheckBox) view.findViewById(R.id.torrent_files_check);
        check.setEnabled(false);
    }

    @Override
    public void update() {
        if (v == null)
            return;

        super.update();

        renameButton.setVisibility(View.GONE);
        toolbar.setVisibility(View.GONE);
    }
}
