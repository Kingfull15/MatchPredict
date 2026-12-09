package com.matchpredict.app.ui;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.matchpredict.app.R;
import com.matchpredict.app.data.Repository;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.LeagueList;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.MemberList;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;

/** Members of one league, leaving it, and the admin's actions. */
public class LeagueDetailsActivity extends BaseActivity {
    static final String LEAGUE_ID = "leagueId";

    private int leagueId;
    private String name = "";
    private MaterialButton exit;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setScreen(R.layout.activity_league_details);
        leagueId = getIntent().getIntExtra(LEAGUE_ID, -1);
        exit = findViewById(R.id.exit);
        findViewById(R.id.back).setOnClickListener(v -> finish());
        repository().changes().observe(this, tick -> load());
        repository().loggedOut().observe(this, loggedOut -> {
            if (loggedOut) {
                restartAt(LoginActivity.class);
            }
        });
    }

    private static final class Details {
        LeagueInfo league;
        MemberList members;
    }

    private void load() {
        repository().run(() -> {
            Details details = new Details();
            LeagueList mine = repository().myLeagues();
            for (LeagueInfo league : mine.leagues) {
                if (league.id == leagueId) {
                    details.league = league;
                    details.members = repository().members(leagueId);
                }
            }
            return details;
        }, (details, error) -> {
            if (isDestroyed()) {
                return;
            }
            if (error != null) {
                if (error instanceof ServiceException
                        && ErrorCode.NOT_MEMBER.equals(((ServiceException) error).code())) {
                    finish();
                } else {
                    Texts.show(findViewById(R.id.error), Texts.error(error));
                }
            } else if (details.league == null) {
                finish(); // Deleted, or this user was removed.
            } else {
                show(details);
            }
        });
    }

    private void show(Details details) {
        Texts.show(findViewById(R.id.error), 0);
        name = details.league.name;
        ((TextView) findViewById(R.id.title)).setText(name);
        boolean admin = details.league.admin;
        ViewGroup list = findViewById(R.id.members);
        list.removeAllViews();
        for (Member member : details.members.members) {
            View row = getLayoutInflater().inflate(R.layout.item_member, list, false);
            boolean isAdmin = member.userId == details.members.adminId;
            ((TextView) row.findViewById(R.id.name)).setText(
                    isAdmin ? getString(R.string.member_admin, member.username) : member.username);
            boolean manage = admin && !isAdmin;
            row.findViewById(R.id.actions).setVisibility(manage ? View.VISIBLE : View.GONE);
            row.findViewById(R.id.kick).setOnClickListener(v -> confirm(
                    getString(R.string.confirm_kick, member.username), R.string.kick,
                    () -> repository().kick(leagueId, member.userId)));
            row.findViewById(R.id.make_admin).setOnClickListener(v -> confirm(
                    getString(R.string.confirm_transfer, member.username), R.string.make_admin,
                    () -> repository().transferAdmin(leagueId, member.userId)));
            list.addView(row);
        }
        exit.setVisibility(View.VISIBLE);
        exit.setText(admin ? R.string.delete_league : R.string.leave_league);
        findViewById(R.id.admin_hint).setVisibility(admin ? View.VISIBLE : View.GONE);
        exit.setOnClickListener(v -> {
            if (admin) {
                confirm(getString(R.string.confirm_delete, name), R.string.delete_league,
                        () -> repository().deleteLeague(leagueId));
            } else {
                confirm(getString(R.string.confirm_leave, name), R.string.leave_league,
                        () -> repository().leave(leagueId));
            }
        });
    }

    private void confirm(String question, @StringRes int action, Repository.Task<Void> task) {
        new MaterialAlertDialogBuilder(this)
                .setMessage(question)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(action, (dialog, which) -> {
                    exit.setEnabled(false);
                    repository().run(task, (done, error) -> {
                        if (isDestroyed()) {
                            return;
                        }
                        exit.setEnabled(true);
                        if (error != null) {
                            Toast.makeText(this, Texts.error(error), Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .show();
    }
}
