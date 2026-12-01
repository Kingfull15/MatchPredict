package com.matchpredict.common.dto;

import java.util.ArrayList;
import java.util.List;

public class SavePredictionsRequest {
    public String matchDayId;
    public List<Prediction> predictions = new ArrayList<>();

    public SavePredictionsRequest() {
    }

    public SavePredictionsRequest(String matchDayId, List<Prediction> predictions) {
        this.matchDayId = matchDayId;
        this.predictions = predictions;
    }
}
