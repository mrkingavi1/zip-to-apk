package com.mrkingavi.avisworld;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class CheckService extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            if (Updater.update(this)) Updater.notify(this, 1, "Avi's World updated", "Open the app to see what is new.");
            Updater.checkPosts(this);
            Updater.checkVideos(this);
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return true; }
}
