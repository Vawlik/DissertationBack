package org.example.model;

/**
 * Расценки для калькуляции совокупной стоимости владения по формуле (2.3):
 * TCO = C_mem + C_cpu + C_net + C_ops.
 *
 * Значения по умолчанию — типовые расценки облачных провайдеров (обоснование
 * приводится в тексте диссертации); могут переопределяться в запросе оценки.
 * Все величины — USD в месяц.
 */
public record TcoPrices(
        Double memoryPricePerGbMonth,      // C_mem: стоимость 1 ГБ ОЗУ в месяц
        Double trafficPricePerGb,          // C_net: стоимость 1 ГБ сетевого трафика
        Double cpuPricePerMillionOps,      // C_cpu: стоимость 1 млн операций (сериализация и т.п.)
        Double opsCostPerNodeMonth         // C_ops: операционные расходы на узел инфраструктуры
) {
    public static final double DEFAULT_MEMORY_PRICE = 4.0;      // USD/ГБ·мес
    public static final double DEFAULT_TRAFFIC_PRICE = 0.05;    // USD/ГБ
    public static final double DEFAULT_CPU_PRICE = 0.20;        // USD/1M операций
    public static final double DEFAULT_OPS_PER_NODE = 20.0;     // USD/узел·мес

    public double memoryPriceOr() {
        return memoryPricePerGbMonth != null && memoryPricePerGbMonth >= 0
                ? memoryPricePerGbMonth : DEFAULT_MEMORY_PRICE;
    }

    public double trafficPriceOr() {
        return trafficPricePerGb != null && trafficPricePerGb >= 0
                ? trafficPricePerGb : DEFAULT_TRAFFIC_PRICE;
    }

    public double cpuPriceOr() {
        return cpuPricePerMillionOps != null && cpuPricePerMillionOps >= 0
                ? cpuPricePerMillionOps : DEFAULT_CPU_PRICE;
    }

    public double opsCostOr() {
        return opsCostPerNodeMonth != null && opsCostPerNodeMonth >= 0
                ? opsCostPerNodeMonth : DEFAULT_OPS_PER_NODE;
    }

    public static TcoPrices defaults() {
        return new TcoPrices(null, null, null, null);
    }
}
