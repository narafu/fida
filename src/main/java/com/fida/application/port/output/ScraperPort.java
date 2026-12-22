package com.fida.application.port.output;

import com.fida.domain.model.ScrapedPost;

public interface ScraperPort {
    ScrapedPost scrape();
}
