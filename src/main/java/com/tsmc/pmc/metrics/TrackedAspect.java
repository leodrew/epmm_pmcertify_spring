package com.tsmc.pmc.metrics;

import io.micrometer.core.instrument.Timer;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

@Aspect
@Component
public class TrackedAspect {

    private final ServiceMetrics serviceMetrics;

    public TrackedAspect(ServiceMetrics serviceMetrics) {
        this.serviceMetrics = serviceMetrics;
    }

    @Around("@within(com.tsmc.pmc.metrics.Tracked) || @annotation(com.tsmc.pmc.metrics.Tracked)")
    public Object timeAround(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature sig = (MethodSignature) pjp.getSignature();
        Class<?> klass = sig.getDeclaringType();
        String method = sig.getName();
        Tracked anno = sig.getMethod().getAnnotation(Tracked.class);
        String methodTag = (anno != null && !anno.value().isBlank()) ? anno.value() : method;

        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            return pjp.proceed();
        } catch (Throwable t) {
            outcome = "failed";
            throw t;
        } finally {
            sample.stop(serviceMetrics.serviceTimer(klass.getSimpleName(), methodTag, outcome));
        }
    }
}