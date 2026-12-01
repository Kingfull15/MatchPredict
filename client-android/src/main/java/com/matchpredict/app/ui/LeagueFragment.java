package com.matchpredict.app.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.matchpredict.app.R;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.PendingRequest;

public class LeagueFragment extends Fragment {
    private MainViewModel model;

    public LeagueFragment() {
        super(R.layout.fragment_league);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        model = new ViewModelProvider(requireActivity()).get(MainViewModel.class);

        view.findViewById(R.id.create_league).setOnClickListener(
                v -> startActivity(new Intent(requireContext(), CreateLeagueActivity.class)));

        TextView code = view.findViewById(R.id.join_code);
        View join = view.findViewById(R.id.join);
        join.setOnClickListener(v -> {
            String value = code.getText().toString().trim();
            if (value.isEmpty()) {
                return;
            }
            join.setEnabled(false);
            model.repository().run(() -> model.repository().join(value), (reply, error) -> {
                join.setEnabled(true);
                if (getContext() == null) {
                    return;
                }
                if (error == null) {
                    code.setText("");
                    toast(getString(R.string.join_sent, reply.leagueName));
                } else {
                    toast(getString(Texts.error(error)));
                }
            });
        });

        view.findViewById(R.id.logout).setOnClickListener(v -> {
            v.setEnabled(false);
            MainActivity activity = (MainActivity) requireActivity();
            model.repository().run(model.repository()::logout,
                    (done, error) -> activity.restartAt(LoginActivity.class));
        });

        ViewGroup codes = view.findViewById(R.id.codes);
        model.leagues.observe(getViewLifecycleOwner(), leagues -> {
            codes.removeAllViews();
            for (LeagueInfo league : leagues) {
                if (league.admin) {
                    addCode(codes, league);
                }
            }
            view.findViewById(R.id.codes_title)
                    .setVisibility(codes.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        });

        ViewGroup requests = view.findViewById(R.id.requests);
        model.requests.observe(getViewLifecycleOwner(), pending -> {
            requests.removeAllViews();
            for (PendingRequest request : pending.requests) {
                addRequest(requests, request);
            }
            view.findViewById(R.id.no_requests)
                    .setVisibility(pending.requests.isEmpty() ? View.VISIBLE : View.GONE);
        });
    }

    private void addCode(ViewGroup parent, LeagueInfo league) {
        TextView row = (TextView) getLayoutInflater().inflate(R.layout.item_code, parent, false);
        row.setText(getString(R.string.league_code, league.name, league.joinCode));
        row.setOnClickListener(v -> {
            ClipboardManager clipboard =
                    (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText(league.name, league.joinCode));
            toast(getString(R.string.code_copied));
        });
        parent.addView(row);
    }

    private void addRequest(ViewGroup parent, PendingRequest request) {
        View row = getLayoutInflater().inflate(R.layout.item_request, parent, false);
        ((TextView) row.findViewById(R.id.text))
                .setText(getString(R.string.request_text, request.username, request.leagueName));
        View accept = row.findViewById(R.id.accept);
        View decline = row.findViewById(R.id.decline);
        View.OnClickListener decide = v -> {
            accept.setEnabled(false);
            decline.setEnabled(false);
            boolean accepted = v == accept;
            model.repository().run(() -> model.repository().decide(request.id, accepted), (done, error) -> {
                if (error != null && getContext() != null) {
                    toast(getString(Texts.error(error)));
                }
                model.refresh();
            });
        };
        accept.setOnClickListener(decide);
        decline.setOnClickListener(decide);
        parent.addView(row);
    }

    private void toast(String text) {
        Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show();
    }
}
