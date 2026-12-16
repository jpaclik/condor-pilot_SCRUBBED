package com.jep.condors.gex.search;

import org.springframework.stereotype.Component;

@Component
public class SpreadWidthPolicy {

    public double decideWidth(double spot) {
        if (spot < 50.0) {
            return 2.5;
        } else if (spot < 150.0) {
            return 5.0;
        } else if (spot < 300.0) {
            return 10.0;
        } else if (spot < 500.0) {
            return 15.0;
        } else {
            return 20.0;
        }
    }
}
