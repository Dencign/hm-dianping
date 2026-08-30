package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.RandomUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.servlet.http.HttpSession;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private final UserMapper userMapper;

    public UserServiceImpl(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public Result sendCode(String phone, HttpSession session) {
        // 1.校验
        boolean invalid = RegexUtils.isPhoneInvalid(phone);
        // 2.处理校验
        if (invalid) {
            return Result.fail("手机号错误");
        }
        // 3.生成验证码
        String code = RandomUtil.randomNumbers(6);
        // 4.保存session
        // session.setAttribute("code", code);
        stringRedisTemplate.opsForValue()
                .set(RedisConstants.LOGIN_CODE_KEY + phone,
                        code,
                        RedisConstants.CACHE_CODE_TTL,
                        TimeUnit.MINUTES);
        // 5.发送验证码 (模拟发送)
        log.debug("发送验证码成功,验证码为 {}",code);
        // 6.返回结果
        return Result.ok();
    }

    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        // 1.校验
        // 1.1 手机号校验
        String phone = loginForm.getPhone();
        if (RegexUtils.isPhoneInvalid(phone)) {
            return Result.fail("手机号错误");
        }
        // 1.2 session验证码校验
        // Object cacheCode = session.getAttribute("code");
        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY + phone);
        String code = loginForm.getCode();
        if (cacheCode == null || !cacheCode.equals(code)) {
            return Result.fail("验证码错误");
        }
        // 2.查询手机号是否存在 select * from tb_user where phone == #{phone}
        User user = query().eq("phone", phone).one();
        // 2.1.用户不存在
        if (user == null) {
            user = createUserWithPhone(phone);
        }
        // 保存用户信息到session session.setAttribute("user", BeanUtil.copyProperties(user, UserDTO.class));
        // 3 保存信息到redis
        // 3.1 生成随机token
        String token = UUID.randomUUID().toString().replace("-", "");
        // 3.2 将user对象转换成hash结构
        UserDTO userDTO = BeanUtil.copyProperties(user, UserDTO.class);
        // Map<String, Object> toMap = BeanUtil.beanToMap(userDTO);
        HashMap<String, String> userToMap = new HashMap<>();
        userToMap.put("id", userDTO.getId().toString());
        userToMap.put("nickName", userDTO.getNickName());
        userToMap.put("icon", userDTO.getIcon());
        String key = RedisConstants.LOGIN_USER_KEY + token;
        stringRedisTemplate.opsForHash().putAll(key, userToMap);
        // 3.3设置存活期
        stringRedisTemplate.expire(key, Duration.ofMinutes(30));

        // 4.存储
        return Result.ok(token);
    }

    public User createUserWithPhone(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(SystemConstants.USER_NICK_NAME_PREFIX + RandomUtil.randomString(10));
        save(user);
        return user;
    }
}
