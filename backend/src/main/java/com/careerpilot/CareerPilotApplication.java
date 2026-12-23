package com.careerpilot;

import com.careerpilot.pdf.PdfExtractionProcess;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class CareerPilotApplication {
    public static void main(String[] args) throws java.io.IOException {
        if (args.length == 1 && args[0].equals("--pdf-extract-worker")) {
            PdfExtractionProcess.childMain();
            return;
        }
        SpringApplication.run(CareerPilotApplication.class, args);
    }
}
