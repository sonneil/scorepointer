package com.scorepointer;

import javafx.application.Application;
import javafx.stage.Stage;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

public class ScorePointerFxApplication extends Application {
    private ConfigurableApplicationContext context;

    @Override
    public void init() {
        context = new SpringApplicationBuilder(ScorePointerApplication.class).run(getParameters().getRaw().toArray(new String[0]));
    }

    @Override
    public void start(Stage stage) {
        context.getBean(ScorePointerUi.class).start(stage);
    }

    @Override
    public void stop() {
        if (context != null) {
            context.close();
        }
    }
}
