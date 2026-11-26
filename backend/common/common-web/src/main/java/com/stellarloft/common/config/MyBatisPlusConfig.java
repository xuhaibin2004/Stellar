package com.stellarloft.common.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置：Mapper 扫描 + 分页插件。
 *
 * <p>分页插件说明：MyBatis-Plus 3.5.9+ 将分页拆分到独立构件 mybatis-plus-jsqlparser
 * （与 starter 同版本 3.5.15）；
 * maxLimit=50 兜底，防止 pageSize 过大拖垮查询。
 */
@Configuration
@MapperScan("com.stellarloft.**.map")
public class MyBatisPlusConfig {

    /** 分页插件：MySQL 方言，单页上限 50 条（超出按 50 截断） */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        pagination.setMaxLimit(50L);
        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
