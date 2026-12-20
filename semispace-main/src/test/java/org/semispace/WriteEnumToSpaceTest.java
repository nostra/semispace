/*
 * Copyright © 2026 Erlend Nossum
 *
 * This file is part of the semispace project.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Description:  See javadoc below
 */

package org.semispace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.semispace.event.SemiAvailabilityEvent;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class WriteEnumToSpaceTest {
    private SemiSpaceInterface space;

    @BeforeAll
    public void setUp() {
        space = SemiSpace.retrieveSpace();
    }

    @Test
    public void documentReadWriteOfEnum() throws InterruptedException {
        EnumListener enumListener = new EnumListener();
        SemiEventRegistration listener = space.notify(ToCheckEnum.FIRST, enumListener, 1000);
        assertFalse(enumListener.triggered);
        SemiLease element = space.write(ToCheckEnum.FIRST, 1000);
        assertTrue(enumListener.latch.await(1, TimeUnit.SECONDS), "Expect latch to count down");
        assertTrue(enumListener.triggered, "Expecting notification to have triggered, but it did not");
        ToCheckEnum first = space.readIfExists(ToCheckEnum.FIRST);
        ToCheckEnum second = space.readIfExists(ToCheckEnum.SECOND);
        assertEquals(ToCheckEnum.FIRST, first);
        assertEquals(ToCheckEnum.FIRST, second, """
                It is logical that a single enum value cannot be mathed. It must reside inside
                a holder object if it is need to discern between them.
                """);
        assertTrue(listener.getLease().cancel());
        assertTrue(element.cancel(), "Element should be removed, as other tests expect an empty space");
    }

    @Test
    public void useEnumWithHolder() throws InterruptedException {
        EnumListener enumListener = new EnumListener();
        SemiEventRegistration listener = space.notify(new EnumHolder(ToCheckEnum.FIRST), enumListener, 1000);
        SemiLease element = space.write(new EnumHolder(ToCheckEnum.FIRST), 1000);
        assertTrue(enumListener.latch.await(1, TimeUnit.SECONDS), "Expect latch to count down");
        EnumHolder first = space.readIfExists(new EnumHolder(ToCheckEnum.FIRST));
        EnumHolder second = space.readIfExists(new EnumHolder(ToCheckEnum.SECOND));
        assertEquals(ToCheckEnum.FIRST, first.toCheckEnum);
        assertNull(second);
        assertTrue(listener.getLease().cancel());
        assertTrue(element.cancel(), "Element should be removed, as other tests expect an empty space");
    }

    private static class EnumListener implements SemiEventListener<SemiAvailabilityEvent> {
        private CountDownLatch latch = new CountDownLatch(1);
        private boolean triggered;

        @Override
        public void notify(SemiAvailabilityEvent theEvent) {
            triggered = true;
            latch.countDown();
        }
    }

    private static class EnumHolder {
        private ToCheckEnum toCheckEnum;

        public EnumHolder() {
        }

        public EnumHolder(ToCheckEnum toCheckEnum) {
            this.toCheckEnum = toCheckEnum;
        }

        public ToCheckEnum getToCheckEnum() {
            return toCheckEnum;
        }

        public void setToCheckEnum(ToCheckEnum toCheckEnum) {
            this.toCheckEnum = toCheckEnum;
        }
    }
}
