package com.alibaba.csp.sentinel.adapter.gateway.sc;

import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPathPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.sc.api.GatewayApiMatcherManager;
import com.alibaba.csp.sentinel.adapter.gateway.sc.route.RouteMatchers;
import org.springframework.web.server.ServerWebExchange;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Extends the adapter's package-private API selection hook. */
public final class MethodAwareSentinelGatewayFilter extends SentinelGatewayFilter {

    public MethodAwareSentinelGatewayFilter(int order) {
        super(order);
    }

    @Override
    public Set<String> pickMatchingApiDefinitions(ServerWebExchange exchange) {
        return GatewayApiMatcherManager.getApiMatcherMap().values().stream()
                .filter(matcher -> {
                    var items = matcher.getApiDefinition().getPredicateItems();
                    if (items == null || items.stream().noneMatch(MethodPath.class::isInstance)) {
                        return matcher.test(exchange);
                    }
                    return items.stream().anyMatch(item -> item instanceof ApiPathPredicateItem path
                            && matches(path, exchange));
                })
                .map(matcher -> matcher.getApiName())
                .collect(Collectors.toSet());
    }

    private static boolean matches(ApiPathPredicateItem item, ServerWebExchange exchange) {
        if (item instanceof MethodPath path && !path.getMethod().equals(exchange.getRequest().getMethod().name())) {
            return false;
        }
        var predicate = switch (item.getMatchStrategy()) {
            case 1 -> RouteMatchers.antPath(item.getPattern());
            case 2 -> RouteMatchers.regexPath(item.getPattern());
            default -> RouteMatchers.exactPath(item.getPattern());
        };
        return predicate.test(exchange);
    }

    public static final class MethodPath extends ApiPathPredicateItem {
        private String method;

        public String getMethod() {
            return method;
        }

        public void setMethod(String method) {
            this.method = method;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof MethodPath path && super.equals(path) && Objects.equals(method, path.method);
        }

        @Override
        public int hashCode() {
            return Objects.hash(super.hashCode(), method);
        }
    }
}
