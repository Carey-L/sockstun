package hev.sockstun;

import android.app.Application;

import com.wanjian.sak.SAK;

public class BaseApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        SAK.init(this, null);
    }
}
