package com.lagradost.cloudstream3.utils

import com.lagradost.cloudstream3.mvvm.logError

class Event<T> {
    private val observers = mutableSetOf<(T) -> Unit>()

    val size: Int get() = observers.size

    operator fun plusAssign(observer: (T) -> Unit) {
        synchronized(observers) {
            observers.add(observer)
        }
    }

    operator fun minusAssign(observer: (T) -> Unit) {
        synchronized(observers) {
            observers.remove(observer)
        }
    }

    operator fun invoke(value: T) {
        synchronized(observers) {
            // A copy, an observer may add or remove one while it is called
            for (observer in observers.toList()) {
                try {
                    observer(value)
                } catch (t: Throwable) {
                    // One that fails must not keep the others from hearing about it
                    logError(t)
                }
            }
        }
    }
}

class EmptyEvent {
    private val observers = mutableSetOf<Runnable>()

    val size: Int get() = observers.size

    operator fun plusAssign(observer: Runnable) {
        synchronized(observers) {
            observers.add(observer)
        }
    }

    operator fun minusAssign(observer: Runnable) {
        synchronized(observers) {
            observers.remove(observer)
        }
    }

    operator fun invoke() {
        synchronized(observers) {
            for (observer in observers.toList()) {
                try {
                    observer.run()
                } catch (t: Throwable) {
                    logError(t)
                }
            }
        }
    }
}
