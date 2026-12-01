package cn.iocoder.yudao.module.foray.procurement.service.code;

/**
 * 采购编号 Service 接口
 *
 * @author foray
 */
public interface ProcurementCodeService {

    /**
     * 生成采购编号：{@code <赛季>-<分类缩写>-<4 位流水>}
     *
     * 取号在数据库内原子完成，多实例并发下不会重复；调用方需在事务中落库，
     * 由 {@code application_no} 唯一索引做最终兜底。
     *
     * @param season    赛季，例如 2027 / 2027赛季
     * @param category1 一级分类中文名
     * @return 形如 2027-BZJ-0001 的编号
     */
    String generateApplicationNo(String season, String category1);

}