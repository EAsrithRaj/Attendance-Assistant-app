package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.model.TimetablePeriod
import com.asrith.attendance.domain.model.TimetablePeriodRevision

data class PeriodPlan(val period: TimetablePeriod, val revisions: List<TimetablePeriodRevision>)
