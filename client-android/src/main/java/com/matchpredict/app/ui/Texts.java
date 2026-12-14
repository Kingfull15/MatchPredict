package com.matchpredict.app.ui;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.StringRes;

import com.matchpredict.app.R;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;

import java.io.IOException;

/** Turns failures into texts from strings.xml. */
final class Texts {
    private Texts() {
    }

    @StringRes
    static int error(Exception e) {
        if (e instanceof IOException) {
            return R.string.error_unreachable;
        }
        if (!(e instanceof ServiceException)) {
            return R.string.error_generic;
        }
        switch (((ServiceException) e).code()) {
            case ErrorCode.UNAUTHORIZED: return R.string.error_unauthorized;
            case ErrorCode.INVALID_USERNAME: return R.string.error_username;
            case ErrorCode.INVALID_EMAIL: return R.string.error_email;
            case ErrorCode.INVALID_PASSWORD: return R.string.error_password;
            case ErrorCode.USERNAME_TAKEN: return R.string.error_username_taken;
            case ErrorCode.EMAIL_TAKEN: return R.string.error_email_taken;
            case ErrorCode.WRONG_CREDENTIALS: return R.string.error_credentials;
            case ErrorCode.INVALID_LEAGUE_NAME: return R.string.error_league_name;
            case ErrorCode.NO_COMPETITION: return R.string.error_no_competition;
            case ErrorCode.CREATION_FAILED: return R.string.error_creation;
            case ErrorCode.UNKNOWN_CODE: return R.string.error_unknown_code;
            case ErrorCode.ALREADY_MEMBER: return R.string.error_already_member;
            case ErrorCode.ALREADY_REQUESTED: return R.string.error_already_requested;
            case ErrorCode.NOT_ADMIN: return R.string.error_not_admin;
            case ErrorCode.NOT_MEMBER: return R.string.error_not_member;
            case ErrorCode.LOCKED: return R.string.error_locked;
            case ErrorCode.INVALID_PREDICTION: return R.string.error_prediction;
            case ErrorCode.INVALID_MESSAGE: return R.string.error_message;
            case ErrorCode.ADMIN_CANNOT_LEAVE: return R.string.error_admin_leave;
            case ErrorCode.UPSTREAM_UNAVAILABLE: return R.string.error_unreachable;
            default: return R.string.error_generic;
        }
    }

    /** Shows the text, or hides the view when the id is 0. */
    static void show(TextView view, @StringRes int text) {
        if (text == 0) {
            view.setVisibility(View.GONE);
        } else {
            view.setText(text);
            view.setVisibility(View.VISIBLE);
        }
    }

    static String competition(Context context, String code) {
        switch (code) {
            case "CL": return context.getString(R.string.competition_cl);
            case "PL": return context.getString(R.string.competition_pl);
            case "SA": return context.getString(R.string.competition_sa);
            case "PD": return context.getString(R.string.competition_pd);
            case "BL1": return context.getString(R.string.competition_bl1);
            case "EL": return context.getString(R.string.competition_el);
            case "UECL": return context.getString(R.string.competition_uecl);
            default: return code;
        }
    }
}
