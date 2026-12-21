package com.cip.controlplane.job.application;

import java.util.List;

/** One page of jobs; {@code next} is the cursor of the following page, or {@code null} on the last page. */
public record JobPage(List<JobListItem> items, String next) {
}
