/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.calendar.test

import kotlin.time.Clock
import kotlin.time.Instant

class CalendarClock(var instant: Instant = Instant.parse("2025-03-21T12:00:00Z")) : Clock {
    override fun now() = instant
}

const val SAMPLE_WEEK = """
{
  "isSuccess": true,
  "data": [
    {"date":"2025-03-21T00:00:00", "occassions":[{"occasion":"A","isHoliday":true}], "occasions":[{"occasion":"B"}],
     "events":[
       {"id":"a","subject":"First","type":3,"startTime":"09:00:00.500","endTime":"10:00","creator":{"userName":"@a:example.org"}},
       {"id":"b","subject":"Second","typeDetail":null,"startTime":"09:00:00.500","endTime":"11:00","isCompleted":true,
        "attendant":[null,{},{"user":{"userName":"@a:example.org"}}],"recurrence":{"type":2}},
       {"id":"c","subject":"Span","startTime":"00:00","endTime":"23:59:00","date":"2025-03-20","end":"2025-03-21",
        "typeDetail":{"color":"#zz9911"},"creator":{"userName":"@a:another.org"},"isCanceled":true},
       {"id":"x","subject":"Invalid","startTime":"invalid"}, {"id":"z"}
     ]},
    {"date":"2025-03-20","events":[{"id":"c","subject":"Span","date":"2025-03-20","end":"2025-03-21","startTime":"00:00","endTime":"23:59",
      "isCanceled":true}]},
    {"date":"2025-03-19","events":null,"occassions":null}
  ]
}
"""
