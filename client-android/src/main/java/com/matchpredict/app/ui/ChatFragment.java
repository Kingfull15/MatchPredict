package com.matchpredict.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.matchpredict.app.R;
import com.matchpredict.app.data.ChatKey;
import com.matchpredict.app.data.PrivateChat;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.Member;

import java.util.ArrayList;
import java.util.List;

/** The league dropdown above the list of chats: global, the league's public one and private ones. */
public class ChatFragment extends Fragment {
    private MainViewModel model;
    private ViewGroup list;
    private View newChat;
    private LeagueInfo league;
    private LiveData<List<PrivateChat>> privateChats;
    private List<PrivateChat> shownPrivate = new ArrayList<>();

    public ChatFragment() {
        super(R.layout.fragment_chat);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        model = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        list = view.findViewById(R.id.chats);
        newChat = view.findViewById(R.id.new_chat);
        privateChats = null;
        league = null;
        LeaguePicker.bind(view.findViewById(R.id.league_spinner), getViewLifecycleOwner(), model);
        model.leagues.observe(getViewLifecycleOwner(), leagues -> choose(selected(leagues)));
        model.selection().observe(getViewLifecycleOwner(), id -> {
            if (model.leagues.getValue() != null) {
                choose(selected(model.leagues.getValue()));
            }
        });
        newChat.setOnClickListener(v -> pickMember());
        choose(null);
    }

    private LeagueInfo selected(List<LeagueInfo> leagues) {
        for (LeagueInfo item : leagues) {
            if (item.id == model.selectedId()) {
                return item;
            }
        }
        return leagues.isEmpty() ? null : leagues.get(0);
    }

    private void choose(LeagueInfo value) {
        boolean sameLeague = league != null && value != null && league.id == value.id;
        league = value;
        newChat.setVisibility(league == null ? View.GONE : View.VISIBLE);
        if (!sameLeague) {
            if (privateChats != null) {
                privateChats.removeObservers(getViewLifecycleOwner());
                privateChats = null;
            }
            shownPrivate = new ArrayList<>();
            if (league != null) {
                privateChats = model.repository().privateChats(league.id);
                privateChats.observe(getViewLifecycleOwner(), chats -> {
                    shownPrivate = chats;
                    render();
                });
            }
        }
        render();
    }

    private void render() {
        list.removeAllViews();
        add(getString(R.string.global_chat), getString(R.string.global_chat_hint), ChatKey.global(), null, "");
        if (league == null) {
            return;
        }
        add(getString(R.string.league_chat, league.name), getString(R.string.league_chat_hint),
                ChatKey.league(league.id), league, "");
        for (PrivateChat chat : shownPrivate) {
            add(chat.getPeerName(), chat.getText(), ChatKey.privateChat(league.id, chat.peerId()), league, chat.getPeerName());
        }
    }

    private void add(String title, String subtitle, ChatKey chat, LeagueInfo of, String peerName) {
        View row = getLayoutInflater().inflate(R.layout.item_chat, list, false);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        ((TextView) row.findViewById(R.id.subtitle)).setText(subtitle);
        row.setOnClickListener(v -> open(chat, of, title, peerName));
        list.addView(row);
    }

    private void open(ChatKey chat, LeagueInfo of, String title, String peerName) {
        startActivity(new Intent(requireContext(), ConversationActivity.class)
                .putExtra(ConversationActivity.CHAT, chat)
                .putExtra(ConversationActivity.LEAGUE, of == null ? null : ConversationActivity.pack(of))
                .putExtra(ConversationActivity.TITLE, title)
                .putExtra(ConversationActivity.PEER, peerName));
    }

    private void pickMember() {
        LeagueInfo of = league;
        newChat.setEnabled(false);
        model.repository().run(() -> model.repository().members(of.id), (members, error) -> {
            if (getContext() == null) {
                return;
            }
            newChat.setEnabled(true);
            if (error != null) {
                Toast.makeText(requireContext(), Texts.error(error), Toast.LENGTH_SHORT).show();
                return;
            }
            List<Member> others = new ArrayList<>();
            for (Member member : members.members) {
                if (member.userId != model.repository().userId()) {
                    others.add(member);
                }
            }
            if (others.isEmpty()) {
                Toast.makeText(requireContext(), R.string.no_other_members, Toast.LENGTH_SHORT).show();
                return;
            }
            CharSequence[] names = new CharSequence[others.size()];
            for (int i = 0; i < names.length; i++) {
                names[i] = others.get(i).username;
            }
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.new_private_chat)
                    .setItems(names, (dialog, which) -> {
                        Member peer = others.get(which);
                        open(ChatKey.privateChat(of.id, peer.userId), of, peer.username, peer.username);
                    })
                    .show();
        });
    }
}
