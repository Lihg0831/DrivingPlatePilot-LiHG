package com.jiakao.ydt.studyplus.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.jiakao.ydt.config.RedisCacheConfig;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.studyplus.dto.SeedBuiltinResultVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 幂等内置多车型/地区/专项题库播种器。
 * 仅在 {@code app.questions.builtin-seed-enabled=true} 且 {@code spring.flyway.enabled=true}
 * 时随应用启动自动幂等补齐；亦可供管理员手动触发 {@code POST /api/questions/seed-builtin}。
 */
@Service
public class MultiLicenseQuestionSeedService implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(MultiLicenseQuestionSeedService.class);

    private final BizQuestionMapper questionMapper;
    private final Environment environment;
    @Nullable
    private final CacheManager cacheManager;

    @Autowired
    public MultiLicenseQuestionSeedService(
            BizQuestionMapper questionMapper,
            Environment environment,
            ObjectProvider<CacheManager> cacheManagerProvider) {
        this(questionMapper, environment,
                cacheManagerProvider == null ? null : cacheManagerProvider.getIfAvailable());
    }

    public MultiLicenseQuestionSeedService(
            BizQuestionMapper questionMapper,
            Environment environment,
            @Nullable CacheManager cacheManager) {
        this.questionMapper = Objects.requireNonNull(questionMapper, "questionMapper");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.cacheManager = cacheManager;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        boolean seedEnabled = Boolean.TRUE.equals(
                environment.getProperty("app.questions.builtin-seed-enabled", Boolean.class, false));
        boolean flywayEnabled = Boolean.TRUE.equals(
                environment.getProperty("spring.flyway.enabled", Boolean.class, false));
        if (!seedEnabled || !flywayEnabled) {
            return;
        }
        try {
            SeedBuiltinResultVO result = seedBuiltinQuestions();
            log.info("multi_license_question_seed_completed inserted={} skipped={} total={}",
                    result.getInsertedCount(), result.getSkippedCount(), result.getTotalSeeds());
        } catch (DataAccessException | NullPointerException ex) {
            log.warn("multi_license_question_seed_skipped reason={}", ex.getClass().getSimpleName());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public SeedBuiltinResultVO seedBuiltinQuestions() {
        List<BizQuestion> seeds = buildCuratedSeeds();
        List<BizQuestion> existing = questionMapper.selectList(
                new QueryWrapper<BizQuestion>().select("id", "subject", "title"));
        Set<String> existingKeys = new HashSet<>();
        if (existing != null) {
            for (BizQuestion q : existing) {
                if (q != null && q.getSubject() != null && q.getTitle() != null) {
                    existingKeys.add(dedupKey(q.getSubject(), q.getTitle()));
                }
            }
        }

        int inserted = 0;
        int skipped = 0;
        LocalDateTime now = LocalDateTime.now();
        for (BizQuestion seed : seeds) {
            String key = dedupKey(seed.getSubject(), seed.getTitle());
            if (!existingKeys.add(key)) {
                skipped++;
                continue;
            }
            seed.setId(null);
            seed.setCreateTime(now);
            if (questionMapper.insert(seed) == 1) {
                inserted++;
            }
        }

        if (inserted > 0) {
            evictQuestionCaches();
        }
        return new SeedBuiltinResultVO(inserted, skipped, seeds.size());
    }

    private void evictQuestionCaches() {
        if (cacheManager == null) {
            return;
        }
        for (String cacheName : List.of(
                RedisCacheConfig.QUESTIONS_SUBJECT_ALL,
                RedisCacheConfig.QUESTIONS_BY_IDS,
                RedisCacheConfig.QUESTIONS_CHAPTERS)) {
            try {
                Cache cache = cacheManager.getCache(cacheName);
                if (cache != null) {
                    cache.clear();
                }
            } catch (RuntimeException ex) {
                log.debug("seed_cache_evict_ignored cache={} err={}", cacheName, ex.getClass().getSimpleName());
            }
        }
    }

    private static String dedupKey(Integer subject, String title) {
        return subject + "::" + title.trim();
    }

    public List<BizQuestion> buildCuratedSeeds() {
        List<BizQuestion> list = new ArrayList<>();

        // 1. C1 / C2 通用核心题（4题）
        list.add(q(1, 1,
                "驾驶小型载客汽车在高速公路上行驶，最高车速不得超过每小时多少公里？",
                "100公里", "110公里", "120公里", "130公里",
                "C",
                "依据《道路交通安全法实施条例》第七十八条，高速公路上行驶的小型载客汽车最高车速不得超过每小时120公里。",
                null, "道路交通安全法", "C1,C2", null, null));
        list.add(q(1, 2,
                "准驾车型为 C2 的驾驶人可以驾驶手动挡小型汽车。",
                "正确", "错误", null, null,
                "B",
                "C2 准驾车型为小型自动挡汽车，不能驾驶手动挡小型汽车（C1）。",
                null, "驾驶证与准驾规定", "C1,C2", null, null));
        list.add(q(4, 1,
                "驾驶小型汽车在雨天湿滑路面行车时，为防止发生水滑现象，下列做法正确的是什么？",
                "适当降低车速，保持安全车距", "急踩制动踏板减速", "加大油门快速通过积水区", "频繁猛打方向盘",
                "A",
                "雨天积水路面高速行驶易产生水滑，应提前降低车速、增大跟车距离并避免急刹猛打方向。",
                null, "恶劣气象与复杂道路安全", "C1,C2", null, null));
        list.add(q(4, 3,
                "驾驶小型汽车夜间通过没有交通信号灯控制的交叉路口时，应当注意哪些事项？",
                "交替使用远近光灯示意", "减速慢行并注意观察横向来车", "优先让右方道路来车先行", "保持远光灯长亮抢行",
                "ABC",
                "夜间无信号灯路口应交替使用远近光灯提示，减速让行并注意右侧来车优先通行原则。",
                null, "文明驾驶与夜间行车", "C1,C2", null, null));

        // 2. A照（大型客车/牵引车/城市公交）专有题（5题）
        list.add(q(1, 1,
                "驾驶大型客车在高速公路上行驶时，其最高车速不得超过每小时多少公里？",
                "90公里", "100公里", "110公里", "120公里",
                "B",
                "根据《道路交通安全法实施条例》第七十八条，除小型载客汽车外，其他机动车（含大型客车）高速公路最高车速不得超过100公里/小时。",
                null, "客货车专项法规", "A", null, null));
        list.add(q(1, 2,
                "驾驶大型客车、重型牵引挂车连续驾驶超过4小时未停车休息或者停车休息时间少于20分钟的，一次记9分。",
                "正确", "错误", null, null,
                "A",
                "依据《道路交通安全违法行为记分管理办法》，连续驾驶中型以上载客汽车、危险物品运输车辆超过4小时未休息或休息不足20分钟的，一次记9分。",
                null, "客货车专项法规", "A,B", null, null));
        list.add(q(1, 1,
                "申请增加重型牵引挂车（A2）准驾车型的，应当已取得驾驶中型客车或大型货车准驾车型资格多少年以上，或取得大型客车准驾车型资格一年以上？",
                "一年以上", "二年以上", "三年以上", "五年以上",
                "B",
                "按《机动车驾驶证申领和使用规定》，申请增驾A2须已取得B1或B2准驾资格二年以上，或A1资格一年以上。",
                null, "客货车专项法规", "A", null, null));
        list.add(q(4, 1,
                "驾驶重型牵引挂车下长坡路段时，为防止行车制动器热衰退失效，应当优先采取哪种措施？",
                "利用发动机制动或缓速器配合间歇制动", "挂空挡滑行省油", "持续踩死行车制动踏板", "熄火靠惯性滑行",
                "A",
                "重型车下长坡严禁空挡滑行或持续踩刹车，应使用低速挡发动机制动及缓速器辅助减速。",
                null, "客货车安全驾驶常识", "A,B", null, null));
        list.add(q(4, 3,
                "驾驶城市公交车（A3）在进出站停靠及起步时，下列哪些做法是安全规范的？",
                "提前开启右转向灯平稳靠边停靠", "确认车门关闭且乘客安全后再起步", "观察左右后视镜及盲区情况", "在机动车道中间直接上下客",
                "ABC",
                "公交车进出站须规范打转向灯靠边停靠，确认乘客上下完毕及盲区安全后平稳驶离，严禁在行车道中间上下客。",
                null, "客货车安全驾驶常识", "A", null, null));

        // 3. B照（中型客车/大型货车）专有题（4题）
        list.add(q(1, 1,
                "驾驶中型以上载客汽车、校车、危险物品运输车辆以外的其他机动车（如大型货车）在高速公路行驶超过规定时速50%以上的，一次记几分？",
                "3分", "6分", "9分", "12分",
                "D",
                "驾驶校车、中型以上载客载货汽车、危险物品运输车辆在高速或城市快速路超速20%以上即记12分；超速50%以上更属记12分严重违法。",
                null, "客货车专项法规", "B", null, null));
        list.add(q(1, 2,
                "大型货车在同方向有三条以上机动车道的城市道路或高速公路上行驶时，应当按规定车道靠右侧行驶，不得长期占用最左侧小客车道。",
                "正确", "错误", null, null,
                "A",
                "多车道高速最左侧通常为小型客车车道，大型货车应按车道指示标志在右侧规定车道行驶。",
                null, "客货车专项法规", "B", null, null));
        list.add(q(4, 1,
                "驾驶大型货车右转弯时，最需要防范“内轮差”和视觉盲区引发的哪类事故？",
                "刮撞同侧非机动车与行人（死亡弯月盲区）", "追尾前方同向车辆", "车辆爆胎", "远光灯眩目",
                "A",
                "大型货车车身长、轴距大，右转弯时前后轮轨迹差形成“内轮差”盲区，极易刮撞右侧行人或非机动车，应做到右转必停、仔细瞭望。",
                null, "客货车安全驾驶常识", "B", null, null));
        list.add(q(4, 2,
                "货车装载货物可以适当遮挡后反射器和号牌，只要不超重即可上路行驶。",
                "正确", "错误", null, null,
                "B",
                "货运装载不得遗洒、飘散，且严禁遮挡号牌、灯光及反光标识，超宽超长超高均属违法行为。",
                null, "客货车安全驾驶常识", "B", null, null));

        // 4. D / E / F 摩托车专有题（5题）
        list.add(q(1, 1,
                "驾驶摩托车上道路行驶时，驾驶人及乘坐人员应当按规定采取哪项安全防护措施？",
                "佩戴符合国家标准的摩托车安全头盔并系紧扣带", "仅驾驶人佩戴头盔即可", "在城区低速行驶可不戴头盔", "佩戴普通工地安全帽代替",
                "A",
                "依据《道路交通安全法》第五十一条，摩托车驾驶人及乘坐人员应当按规定戴安全头盔。",
                null, "摩托车专项法规", "D,E,F", null, null));
        list.add(q(1, 1,
                "轻便摩托车（准驾车型 F）在道路上行驶时，下列关于载人的说法正确的是哪一项？",
                "可以搭载一名成年人", "可以搭载一名十二周岁以下儿童", "不得载人", "安装后座即可载人",
                "C",
                "依据《道路交通安全法实施条例》第五十五条，轻便摩托车（F照）不得载人。",
                null, "摩托车专项法规", "D,E,F", null, null));
        list.add(q(1, 2,
                "取得普通三轮摩托车（D）驾驶证的驾驶人，准予驾驶普通二轮摩托车（E）和轻便摩托车（F）。",
                "正确", "错误", null, null,
                "A",
                "摩托车准驾层级为 D 包含 E、F；E 包含 F；F 仅可驾驶轻便摩托车。",
                null, "摩托车专项法规", "D,E,F", null, null));
        list.add(q(4, 1,
                "驾驶二轮摩托车（E）通过交叉路口或湿滑标线转弯时，正确的操作方式是什么？",
                "提前减速，保持车身尽量直立平稳通过", "高速压弯倾斜通过", "在斑马线白色标线上急刹车", "单手扶把调整后视镜",
                "A",
                "湿滑标线与井盖表面摩擦系数极低，摩托车通过时应提前降速、减少倾角并避免急刹。",
                null, "摩托车安全驾驶常识", "D,E", null, null));
        list.add(q(4, 2,
                "摩托车在没有划分中心线和机动车道与非机动车道的道路上行驶时，应当在道路最左侧行驶。",
                "正确", "错误", null, null,
                "B",
                "同方向只有一条车道或未划定车道的道路，摩托车应靠道路右侧通行，注意避让非机动车和行人。",
                null, "摩托车安全驾驶常识", "D,E,F", null, null));

        // 5. 交通标志专项（TRAFFIC_SIGN，配 /signs/*.svg，8题）
        list.add(q(1, 1,
                "如图所示，该交通标志表示前方路段的最高限制速度是多少？",
                "最高车速不得超过40公里/小时", "最低车速不得低于40公里/小时", "建议车速40公里/小时", "解除限速40公里/小时",
                "A",
                "红圈白底黑字为禁令标志中的“最高限速”标志，表示该路段最高时速不得超过40km/h。",
                "/signs/speed-limit-40.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，这个红底白横杠的交通标志含义是什么？",
                "禁止通行", "禁止驶入", "禁止停车", "单行道指示",
                "B",
                "红圆圈中间一条白色水平横杠为“禁止驶入”标志，常设于单行道出口或禁止车辆进入的路口。",
                "/signs/no-entry.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，白色圆圈加红色边框的交通标志表示什么含义？",
                "禁止驶入", "禁止通行", "减速让行", "注意行人",
                "B",
                "红圈白底无任何图案的禁令标志表示“禁止通行”，即禁止一切车辆和行人通行。",
                "/signs/no-passing.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，这个红圈斜杠划掉喇叭的标志表示什么？",
                "禁止鸣喇叭", "允许按喇叭提示", "前方有施工噪音", "仅限夜间鸣喇叭",
                "A",
                "喇叭图案加红色斜杠表示“禁止鸣喇叭”，常见于医院、学校及居民区禁鸣路段。",
                "/signs/no-honking.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，红色八角形写有“停”字的标志要求驾驶人如何操作？",
                "减速观察后直接通过", "必须在停止线以外停车瞭望，确认安全后方可通过", "仅在有横向来车时停车", "鸣喇叭示意后加速通过",
                "B",
                "八角形“停”字标志为“停车让行”标志，无论是否有来车都必须先在停止线外完全停车观察。",
                "/signs/stop-yield.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，倒立三角形写有“让”字的标志表示什么含义？",
                "停车让行", "减速让行", "禁止超车", "注意危险",
                "B",
                "倒立红边白底三角形写有“让”字为“减速让行”标志，提示驾驶人减速并让主干道车辆先行。",
                "/signs/slow-yield.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，蓝底圆形内有三个白色首尾相连箭头的标志表示什么？",
                "只准掉头", "环岛行驶", "禁止左转", "前方分流",
                "B",
                "圆形蓝底三箭头构成圆环为“环岛行驶”指示标志，指示车辆按逆时针方向绕行环岛。",
                "/signs/roundabout.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));
        list.add(q(1, 1,
                "如图所示，黄色三角形内有两个牵手小人的警告标志提示前方是什么区域？",
                "注意行人", "注意儿童（学校/幼儿园路段）", "人行天桥", "非机动车通道",
                "B",
                "黄色三角形内一大一小牵手小人为“注意儿童”警告标志，常见于小学、幼儿园周边路段。",
                "/signs/watch-children.svg", "交通标志标线", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_TRAFFIC_SIGN));

        // 6. 交警手势专项（POLICE_GESTURE，配 /signs/*.svg，6题）
        list.add(q(1, 1,
                "如图所示，交警左臂向前上方直伸、掌心向前，这是什么交通指挥手势？",
                "直行信号", "停止信号", "左转弯信号", "减速慢行信号",
                "B",
                "左臂向前上方直伸且掌心向前，表示“停止信号”，要求前方车辆在停止线外停车等候。",
                "/signs/gesture-stop.svg", "交警手势信号", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_POLICE_GESTURE));
        list.add(q(1, 1,
                "如图所示，交警两臂向左右平伸、随后右臂向左摆动，表示什么信号？",
                "直行信号", "变道信号", "靠边停车信号", "左转弯待转信号",
                "A",
                "双臂左右平伸后右臂向左水平摆动，表示“直行信号”，准许左右两方直行车辆通行。",
                "/signs/gesture-straight.svg", "交警手势信号", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_POLICE_GESTURE));
        list.add(q(1, 1,
                "如图所示，交警右臂向前平伸、左手在下方水平摆动，表示哪种手势信号？",
                "右转弯信号", "左转弯信号", "左转弯待转信号", "停止信号",
                "B",
                "右臂向前平伸定直行边界、左手在腰下向右水平摆动，为“左转弯信号”。",
                "/signs/gesture-left-turn.svg", "交警手势信号", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_POLICE_GESTURE));
        list.add(q(1, 1,
                "如图所示，交警左臂向左下方斜伸并上下摆动，该手势指示车辆如何通行？",
                "左转弯待转信号，准许左转车进入待转区等候", "立即右转弯", "减速靠边停车", "直行加速通过",
                "A",
                "左臂向左下方平伸上下摆动为“左转弯待转信号”，准许左转车辆提前进入路口待转区等候放行。",
                "/signs/gesture-left-wait.svg", "交警手势信号", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_POLICE_GESTURE));
        list.add(q(1, 1,
                "如图所示，交警左臂向前平伸、右手在下方水平摆动，这代表什么信号？",
                "左转弯信号", "右转弯信号", "变道信号", "减速慢行信号",
                "B",
                "左臂向前平伸、右手在腰下向左水平摆动，表示准许车辆右转弯（右转弯信号）。",
                "/signs/gesture-right-turn.svg", "交警手势信号", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_POLICE_GESTURE));
        list.add(q(1, 1,
                "如图所示，交警左臂高举直伸提示停止、右臂向左下方反复摆动，该手势含义是什么？",
                "变道信号", "减速慢行信号", "示意车辆靠边停车信号", "直行信号",
                "C",
                "左手举停、右手指向路边并向左下方摆动，为“示意车辆靠边停车信号”。",
                "/signs/gesture-pull-over.svg", "交警手势信号", "C1,C2,A,B,D,E,F", null, QuestionQueryService.TOPIC_POLICE_GESTURE));

        // 7. 地方特色交规题（HB / BJ / GD / SH，4题）
        list.add(q(1, 1,
                "【湖北地方题】在武汉市长江大桥、江汉桥等实行单双号限行的跨江桥梁通行时，小型载客汽车驾驶人应当注意什么？",
                "按车牌尾号及通行时段限行规定通行，避开禁行时段", "仅限外地车辆限行，本地车全天不限", "可在桥面实线路段随意变道超车", "夜间无需遵守限速规定",
                "A",
                "湖北武汉部分核心跨江桥梁与过江隧道在指定高峰时段执行尾号/单双号及变道抓拍管理，驾驶人需留意桥头LED限行提示牌。",
                null, "地方交规与城市限行", "C1,C2,A,B", "HB", null));
        list.add(q(1, 1,
                "【北京地方题】在北京城市道路高峰时段进入公交专用车道区域行驶时，普通社会小型客车应当如何通行？",
                "严禁在专用时段内驶入公交专用道，转弯借道须在虚线处确认安全后及时驶离", "只要公交车不在前方即可借用行驶", "周末和工作日规则完全一致无需看标牌", "可长期占用作为超车道",
                "A",
                "北京公交专用道在标牌规定时段内仅限公交及合规车辆使用，社会车辆不得违法占用，仅可在允许借道的路口虚线区域规范变道。",
                null, "地方交规与城市限行", "C1,C2,A,B", "BJ", null));
        list.add(q(1, 1,
                "【广东地方题】在广东部分城市快速路设置的“多乘员车辆专用车道（HOV车道）”于指定时段通行时，符合通行条件的是哪种车辆？",
                "车内实载人数达到规定（通常为2人及以上）的小型客车", "仅驾驶人1人驾驶的新能源汽车", "任意大型货车", "空载出租车",
                "A",
                "深圳、广州等广东城市HOV多乘员车道在限行时段要求车内乘员（含驾驶人）达到2人及以上方可使用。",
                null, "地方交规与城市限行", "C1,C2", "GD", null));
        list.add(q(1, 1,
                "【上海地方题】在上海高架快速路及外环线以内区域驾驶机动车时，下列哪项地方通行规定是正确的？",
                "外环线以内区域全天禁止鸣喇叭，部分高架高峰时段限行外省市号牌小客车", "高架道路允许实习期驾驶人独自上路", "外环以内夜间可以短促鸣笛催促前车", "货车可全天自由通行内环高架",
                "A",
                "上海市外环线以内实行全天禁鸣喇叭规定，同时延安、南北等高架快速路对特定号牌及货车设有分时段限行管控。",
                null, "地方交规与城市限行", "C1,C2,A,B", "SH", null));

        return list;
    }

    private static BizQuestion q(
            int subject,
            int qType,
            String title,
            String optionA,
            String optionB,
            String optionC,
            String optionD,
            String answer,
            String analysis,
            String imageUrl,
            String chapter,
            String licenseTypes,
            String regionCode,
            String specialTopic) {
        BizQuestion q = new BizQuestion();
        q.setSubject(subject);
        q.setQType(qType);
        q.setTitle(title);
        q.setOptionA(optionA);
        q.setOptionB(optionB);
        q.setOptionC(optionC);
        q.setOptionD(optionD);
        q.setAnswer(answer);
        q.setAnalysis(analysis);
        q.setImageUrl(imageUrl);
        q.setChapter(chapter);
        q.setLicenseTypes(licenseTypes);
        q.setRegionCode(regionCode);
        q.setSpecialTopic(specialTopic);
        return q;
    }
}
