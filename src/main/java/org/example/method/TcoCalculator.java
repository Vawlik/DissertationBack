package org.example.method;

import org.example.model.TcoPrices;
import org.example.sim.SimParams;
import org.example.sim.SimulationResult;
import org.example.sim.StrategySimProfile;

/**
 * Алгоритмическая калькуляция совокупной стоимости владения кэширующим слоем —
 * формула (2.3) магистерской:
 * <pre>
 *     TCO = C_mem + C_cpu + C_net + C_ops
 * </pre>
 * Каждый компонент вычисляется из телеметрических счётчиков симуляции с
 * масштабированием результатов прогона на месячный объём запросов и пересчётом
 * в эквивалент стоимости облачных ресурсов ({@link TcoPrices}).
 */
public final class TcoCalculator {

    /** Длительность месяца, секунд (30 дней — стандартное биллинговое допущение). */
    private static final double MONTH_SECONDS = 30.0 * 24 * 3600;

    private TcoCalculator() {
    }

    /**
     * Разбивка TCO по компонентам (2.3), USD/мес.
     *
     * @param memoryCost     C_mem — provisioning памяти кэширующих узлов
     * @param cpuCost        C_cpu — сериализация/десериализация (масштабируется на месяц)
     * @param netCost        C_net — трафик синхронизации узлов и возврата промахов к источнику
     * @param opsCost        C_ops — операционные расходы инфраструктуры (узлы × расценка)
     * @param total          итоговая TCO
     */
    public record TcoBreakdown(double memoryCost, double cpuCost, double netCost, double opsCost, double total) {
    }

    /** Месячная TCO кэширующего слоя стратегии. */
    public static TcoBreakdown monthly(SimulationResult sim, SimParams params,
                                       StrategySimProfile profile, TcoPrices prices) {
        TcoPrices p = prices != null ? prices : TcoPrices.defaults();
        double scale = monthlyScale(sim, params);

        double memoryCost = (sim.economy().peakMemoryUsedMb() / 1024.0) * p.memoryPriceOr();
        double cpuCost = sim.economy().serializationOps() * scale / 1_000_000.0 * p.cpuPriceOr();
        double netCost = sim.economy().networkBytes() * scale / 1_000_000_000.0 * p.trafficPriceOr();
        double opsCost = profile.nodes() * p.opsCostOr();

        double total = memoryCost + cpuCost + netCost + opsCost;
        return new TcoBreakdown(memoryCost, cpuCost, netCost, opsCost, total);
    }

    /**
     * Месячная TCO гипотетического сценария «без кэша»: каждое чтение обслуживается
     * источником (сериализация + трафик). Служит базой нормировки u_tco и точкой
     * сравнения для функции безубыточности кэширования (2.6).
     */
    public static TcoBreakdown monthlyNoCache(SimulationResult sim, SimParams params, TcoPrices prices) {
        TcoPrices p = prices != null ? prices : TcoPrices.defaults();
        double scale = monthlyScale(sim, params);
        double objectBytes = params.objectSizeKbOr() * 1024.0;

        // Каждое чтение — промах: сериализация на источнике + передача объекта
        long forcedFetches = sim.readRequests();
        double cpuCost = forcedFetches * 2 * scale / 1_000_000.0 * p.cpuPriceOr();
        double netCost = forcedFetches * objectBytes * scale / 1_000_000_000.0 * p.trafficPriceOr();

        return new TcoBreakdown(0.0, cpuCost, netCost, 0.0, cpuCost + netCost);
    }

    /** Коэффициент масштабирования: доля месячного объёма запросов, покрытая прогоном. */
    private static double monthlyScale(SimulationResult sim, SimParams params) {
        double monthlyRequests = params.assumedRpsOr() * MONTH_SECONDS;
        return sim.totalRequests() <= 0 ? 0.0 : monthlyRequests / sim.totalRequests();
    }
}
