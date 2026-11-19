package io.github.arsenihv.cs2ql.api;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The web app's own routes, which the single page handles in the browser: a shared result link opens the app. */
@Controller
public class WebRoutes {

    @GetMapping({"/r/{hash}/{version}", "/about"})
    public String app() {
        return "forward:/index.html";
    }
}
