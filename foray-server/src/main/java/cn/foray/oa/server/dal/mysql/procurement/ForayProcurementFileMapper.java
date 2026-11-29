package cn.foray.oa.server.dal.mysql.procurement;

import cn.foray.oa.server.dal.dataobject.procurement.ForayProcurementFileDO;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

/**
 * 采购附件 Mapper。
 */
@Mapper
public interface ForayProcurementFileMapper extends BaseMapperX<ForayProcurementFileDO> {

    /**
     * 按采购单取附件。
     */
    default List<ForayProcurementFileDO> selectListByProcurementId(Long procurementId) {
        return selectList(new LambdaQueryWrapper<ForayProcurementFileDO>()
                .eq(ForayProcurementFileDO::getProcurementId, procurementId)
                .orderByAsc(ForayProcurementFileDO::getKind)
                .orderByAsc(ForayProcurementFileDO::getId));
    }

    /**
     * 批量按采购单编号取附件（列表页一次查完，避免 N+1）。
     */
    default List<ForayProcurementFileDO> selectListByProcurementIds(Collection<Long> procurementIds) {
        if (procurementIds == null || procurementIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapper<ForayProcurementFileDO>()
                .in(ForayProcurementFileDO::getProcurementId, procurementIds)
                .orderByAsc(ForayProcurementFileDO::getKind)
                .orderByAsc(ForayProcurementFileDO::getId));
    }

    /**
     * 统计某文件被哪些采购单引用（删除前的引用检查，对齐审计 P1-1 的孤儿附件问题）。
     */
    default List<ForayProcurementFileDO> selectListByFileId(Long fileId) {
        return selectList(new LambdaQueryWrapper<ForayProcurementFileDO>()
                .eq(ForayProcurementFileDO::getFileId, fileId));
    }

    /**
     * 删除某采购单的全部附件（逻辑删除；更新附件列表时整体重建）。
     */
    default int deleteByProcurementId(Long procurementId) {
        return delete(new LambdaQueryWrapper<ForayProcurementFileDO>()
                .eq(ForayProcurementFileDO::getProcurementId, procurementId));
    }

}
