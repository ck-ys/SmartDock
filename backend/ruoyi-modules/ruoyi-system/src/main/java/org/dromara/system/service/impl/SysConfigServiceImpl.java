package org.dromara.system.service.impl;

import cn.hutool.core.convert.Convert;
import cn.hutool.core.lang.Dict;
import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.CacheNames;
import org.dromara.common.core.utils.DateUtils;

import java.math.BigDecimal;
import java.util.Date;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.ObjectUtils;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.redis.utils.CacheUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.domain.vo.SysConfigVo;
import org.dromara.system.mapper.SysConfigMapper;
import org.dromara.system.service.ISysConfigService;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 参数配置 服务层实现
 *
 * @author Lion Li
 */
@RequiredArgsConstructor
@Service
public class SysConfigServiceImpl implements ISysConfigService, ConfigService {

    private static final String PRICING_DENIED_MESSAGE = "定价配置请在定价中心维护";
    private static final String STANDARD_MULTIPLIER_KEY = "ai.credit.standard-multiplier";
    private static final String PROVIDER_MULTIPLIER_PREFIX = "ai.credit.provider-multiplier.";
    private static final String MODEL_MULTIPLIER_PREFIX = "ai.credit.model-multiplier.";
    private static final String COST_PREFIX = "ai.credit.cost.";

    private final SysConfigMapper baseMapper;

    /**
     * 是否定价中心专用配置键（默认/厂商/模型倍率与成本价，含 .pending 预约键）。
     * 这些键只能由定价中心通过 SysConfigMapper 显式直查直写，通用参数配置一律拒绝。
     */
    public static boolean isPricingKey(String configKey) {
        if (StringUtils.isBlank(configKey)) {
            return false;
        }
        String key = configKey.trim();
        return key.equals(STANDARD_MULTIPLIER_KEY)
            || key.startsWith(STANDARD_MULTIPLIER_KEY + ".")
            || key.startsWith(PROVIDER_MULTIPLIER_PREFIX)
            || key.startsWith(MODEL_MULTIPLIER_PREFIX)
            || key.startsWith(COST_PREFIX);
    }

    private static boolean isMultiplierKey(String configKey) {
        String key = configKey.trim();
        return key.equals(STANDARD_MULTIPLIER_KEY)
            || key.startsWith(STANDARD_MULTIPLIER_KEY + ".")
            || key.startsWith(PROVIDER_MULTIPLIER_PREFIX)
            || key.startsWith(MODEL_MULTIPLIER_PREFIX);
    }

    /**
     * 定价键值格式与倍率下限校验（防御性下沉：即使有调用绕过 Controller 也拦住非法值）。
     */
    private static void validatePricingValue(String configKey, String configValue) {
        if (!isPricingKey(configKey)) {
            return;
        }
        String value = configValue == null ? "" : configValue.trim();
        if (value.isEmpty()) {
            throw new ServiceException("定价配置值不能为空", 400);
        }
        String[] parts = value.split("\\|", -1);
        if (isMultiplierKey(configKey)) {
            BigDecimal multiplier;
            try {
                multiplier = new BigDecimal(parts[0].trim());
            } catch (Exception e) {
                throw new ServiceException("倍率格式不正确", 400);
            }
            if (multiplier.compareTo(BigDecimal.ONE) < 0) {
                throw new ServiceException("倍率不能小于 1", 400);
            }
        } else if (configKey.trim().startsWith(COST_PREFIX)) {
            if (parts.length < 4 || !"CNY".equals(parts[0].trim())) {
                throw new ServiceException("成本价格式不正确", 400);
            }
            for (int i = 1; i <= 3; i++) {
                try {
                    BigDecimal price = new BigDecimal(parts[i].trim());
                    if (price.signum() < 0) {
                        throw new NumberFormatException("negative");
                    }
                } catch (Exception e) {
                    throw new ServiceException("成本价格式不正确", 400);
                }
            }
        }
    }

    private static void excludePricingKeys(LambdaQueryWrapper<SysConfig> lqw) {
        lqw.apply("(config_key IS NULL OR (config_key <> {0} AND config_key NOT LIKE {1} AND config_key NOT LIKE {2} AND config_key NOT LIKE {3} AND config_key NOT LIKE {4}))",
            STANDARD_MULTIPLIER_KEY,
            STANDARD_MULTIPLIER_KEY + ".%",
            PROVIDER_MULTIPLIER_PREFIX + "%",
            MODEL_MULTIPLIER_PREFIX + "%",
            COST_PREFIX + "%");
    }

    /**
     * 分页查询参数配置列表
     *
     * @param config    查询条件
     * @param pageQuery 分页参数
     * @return 参数配置分页列表
     */
    @Override
    public TableDataInfo<SysConfigVo> selectPageConfigList(SysConfigBo config, PageQuery pageQuery) {
        LambdaQueryWrapper<SysConfig> lqw = buildQueryWrapper(config);
        Page<SysConfigVo> page = baseMapper.selectVoPage(pageQuery.build(), lqw);
        return TableDataInfo.build(page);
    }

    /**
     * 查询参数配置信息
     *
     * @param configId 参数配置ID
     * @return 参数配置信息
     */
    @Override
    public SysConfigVo selectConfigById(Long configId) {
        SysConfigVo vo = baseMapper.selectVoById(configId);
        if (vo != null && isPricingKey(vo.getConfigKey())) {
            throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
        }
        return vo;
    }

    /**
     * 根据键名查询参数配置信息
     *
     * @param configKey 参数key
     * @return 参数键值
     */
    @Cacheable(cacheNames = CacheNames.SYS_CONFIG, key = "#configKey")
    @Override
    public String selectConfigByKey(String configKey) {
        if (isPricingKey(configKey)) {
            throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
        }
        SysConfig retConfig = baseMapper.selectOne(new LambdaQueryWrapper<SysConfig>()
            .eq(SysConfig::getConfigKey, configKey));
        return ObjectUtils.notNullGetter(retConfig, SysConfig::getConfigValue, StringUtils.EMPTY);
    }

    /**
     * 获取注册开关
     *
     * @param tenantId 租户id
     * @return true开启，false关闭
     */
    @Override
    public boolean selectRegisterEnabled(String tenantId) {
        String configValue = TenantHelper.dynamic(tenantId, () ->
            this.selectConfigByKey("sys.account.registerUser")
        );
        return Convert.toBool(configValue);
    }

    /**
     * 查询参数配置列表
     *
     * @param config 参数配置信息
     * @return 参数配置集合
     */
    @Override
    public List<SysConfigVo> selectConfigList(SysConfigBo config) {
        LambdaQueryWrapper<SysConfig> lqw = buildQueryWrapper(config);
        return baseMapper.selectVoList(lqw);
    }

    private LambdaQueryWrapper<SysConfig> buildQueryWrapper(SysConfigBo bo) {
        Map<String, Object> params = bo.getParams();
        Date beginTime = DateUtils.parseDate(params.get("beginTime"));
        Date endTime = DateUtils.parseDate(params.get("endTime"));
        LambdaQueryWrapper<SysConfig> lqw = Wrappers.lambdaQuery();
        lqw.like(StringUtils.isNotBlank(bo.getConfigName()), SysConfig::getConfigName, bo.getConfigName());
        lqw.eq(StringUtils.isNotBlank(bo.getConfigType()), SysConfig::getConfigType, bo.getConfigType());
        lqw.like(StringUtils.isNotBlank(bo.getConfigKey()), SysConfig::getConfigKey, bo.getConfigKey());
        lqw.between(beginTime != null && endTime != null,
            SysConfig::getCreateTime, beginTime, endTime);
        excludePricingKeys(lqw);
        lqw.orderByAsc(SysConfig::getConfigId);
        return lqw;
    }

    /**
     * 新增参数配置
     *
     * @param bo 参数配置信息
     * @return 结果
     */
    @CachePut(cacheNames = CacheNames.SYS_CONFIG, key = "#bo.configKey")
    @Override
    public String insertConfig(SysConfigBo bo) {
        if (isPricingKey(bo.getConfigKey())) {
            validatePricingValue(bo.getConfigKey(), bo.getConfigValue());
            throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
        }
        SysConfig config = MapstructUtils.convert(bo, SysConfig.class);
        int row = baseMapper.insert(config);
        if (row > 0) {
            return config.getConfigValue();
        }
        throw new ServiceException("操作失败");
    }

    /**
     * 修改参数配置
     *
     * @param bo 参数配置信息
     * @return 结果
     */
    @CachePut(cacheNames = CacheNames.SYS_CONFIG, key = "#bo.configKey")
    @Override
    public String updateConfig(SysConfigBo bo) {
        if (isPricingKey(bo.getConfigKey())) {
            validatePricingValue(bo.getConfigKey(), bo.getConfigValue());
            throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
        }
        SysConfig temp = null;
        if (bo.getConfigId() != null) {
            temp = baseMapper.selectById(bo.getConfigId());
            if (temp != null && isPricingKey(temp.getConfigKey())) {
                throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
            }
        }
        int row = 0;
        SysConfig config = MapstructUtils.convert(bo, SysConfig.class);
        if (config.getConfigId() != null) {
            if (temp != null && !StringUtils.equals(temp.getConfigKey(), config.getConfigKey())) {
                CacheUtils.evict(CacheNames.SYS_CONFIG, temp.getConfigKey());
            }
            row = baseMapper.updateById(config);
        } else {
            CacheUtils.evict(CacheNames.SYS_CONFIG, config.getConfigKey());
            row = baseMapper.update(config, new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, config.getConfigKey()));
        }
        if (row > 0) {
            return config.getConfigValue();
        }
        throw new ServiceException("操作失败");
    }

    /**
     * 批量删除参数信息
     *
     * @param configIds 需要删除的参数ID
     */
    @Override
    public void deleteConfigByIds(List<Long> configIds) {
        List<SysConfig> list = baseMapper.selectByIds(configIds);
        list.forEach(config -> {
            if (isPricingKey(config.getConfigKey())) {
                throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
            }
            if (StringUtils.equals(SystemConstants.YES, config.getConfigType())) {
                throw new ServiceException("内置参数【{}】不能删除", config.getConfigKey());
            }
            CacheUtils.evict(CacheNames.SYS_CONFIG, config.getConfigKey());
        });
        baseMapper.deleteByIds(configIds);
    }

    /**
     * 重置参数缓存数据
     */
    @Override
    public void resetConfigCache() {
        CacheUtils.clear(CacheNames.SYS_CONFIG);
    }

    /**
     * 校验参数键名是否唯一
     *
     * @param config 参数配置信息
     * @return 结果
     */
    @Override
    public boolean checkConfigKeyUnique(SysConfigBo config) {
        if (isPricingKey(config.getConfigKey())) {
            throw new ServiceException(PRICING_DENIED_MESSAGE, 403);
        }
        boolean exist = baseMapper.exists(new LambdaQueryWrapper<SysConfig>()
            .eq(SysConfig::getConfigKey, config.getConfigKey())
            .ne(ObjectUtil.isNotNull(config.getConfigId()), SysConfig::getConfigId, config.getConfigId()));
        return !exist;
    }

    /**
     * 根据参数 key 获取参数值
     *
     * @param configKey 参数 key
     * @return 参数值
     */
    @Override
    public String getConfigValue(String configKey) {
        return SpringUtils.getAopProxy(this).selectConfigByKey(configKey);
    }

    /**
     * 根据参数 key 获取 Map 类型的配置
     *
     * @param configKey 参数 key
     * @return Dict 对象，如果配置为空或无法解析，返回空 Dict
     */
    @Override
    public Dict getConfigMap(String configKey) {
        String configValue = getConfigValue(configKey);
        return JsonUtils.parseMap(configValue);
    }

    /**
     * 根据参数 key 获取 Map 类型的配置列表
     *
     * @param configKey 参数 key
     * @return Dict 列表，如果配置为空或无法解析，返回空列表
     */
    @Override
    public List<Dict> getConfigArrayMap(String configKey) {
        String configValue = getConfigValue(configKey);
        return JsonUtils.parseArrayMap(configValue);
    }

    /**
     * 根据参数 key 获取指定类型的配置对象
     *
     * @param configKey 参数 key
     * @param clazz     目标对象类型
     * @return 对象实例，如果配置为空或无法解析，返回 null
     */
    @Override
    public <T> T getConfigObject(String configKey, Class<T> clazz) {
        String configValue = getConfigValue(configKey);
        return JsonUtils.parseObject(configValue, clazz);
    }

    /**
     * 根据参数 key 获取指定类型的配置列表=
     *
     * @param configKey 参数 key
     * @param clazz     目标元素类型
     * @return 指定类型列表，如果配置为空或无法解析，返回空列表
     */
    @Override
    public <T> List<T> getConfigArray(String configKey, Class<T> clazz) {
        String configValue = getConfigValue(configKey);
        return JsonUtils.parseArray(configValue, clazz);
    }

}
