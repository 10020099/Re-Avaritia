/**
 * 无尽套「状态层防护」。
 *
 * <h2>代码规则：两类代码，两套标准</h2>
 *
 * <p>本包及相关 Mixin 里能不能出现第三方模组的类名，取决于这段代码<b>在做什么</b>：</p>
 *
 * <table border="1">
 *   <caption>取舍标准</caption>
 *   <tr>
 *     <th>类别</th>
 *     <th>是否允许出现第三方模组名</th>
 *     <th>理由</th>
 *   </tr>
 *   <tr>
 *     <td>
 *       <b>攻防对抗</b><br>
 *       血量篡改、死亡判定伪造、实体清除、对象头改写、伤害管线绕过……
 *     </td>
 *     <td><b>禁止</b></td>
 *     <td>
 *       攻防的本质是「机制 vs 机制」，不是「插件 vs 插件」。
 *       一旦针对某个具体模组写下判定，对方改个名字就失效；更糟的是整个代码库会
 *       退化成一串靶场清单，既没法开源，也没法长期维护。
 *       这一层只认<b>通用不变量</b>（见下）。
 *     </td>
 *   </tr>
 *   <tr>
 *     <td>
 *       <b>功能兼容</b><br>
 *       女仆护甲槽位、其它模组的数据结构适配、能力系统对接……
 *     </td>
 *     <td><b>必须</b></td>
 *     <td>
 *       兼容层要<b>读对方的数据</b>，不可能不知道对方的类型。
 *       这类代码天生就是指名道姓的——不写名字就等于不支持。
 *       所以它不但允许，而且必须写清楚。
 *     </td>
 *   </tr>
 * </table>
 *
 * <h3>一句话判据</h3>
 * <blockquote>
 *   先问自己：<b>我是在防它，还是在接它？</b><br>
 *   防它 → 不写名字，写不变量。<br>
 *   接它 → 必须写名字，否则接不上。
 * </blockquote>
 *
 * <h2>攻防层认的通用不变量</h2>
 *
 * <table border="1">
 *   <caption>每一层对应一条不变量，都不含任何模组特征</caption>
 *   <tr><th>层</th><th>不变量</th></tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.IdentityWard}</td>
 *     <td>实体的运行时类，不该在创建之后改变。<br>
 *         判据：<i>和第一次见到时不一样</i>。</td>
 *   </tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.HealthWard}</td>
 *     <td>受保护实体的血量由本模组裁定；血量读数不可信时，读同步槽的存储值。<br>
 *         判据：<i>声明上限 vs 实际写入</i>。</td>
 *   </tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.ErasureWard}</td>
 *     <td>受保护实体不该被移除，也不该被写上 {@code dead} 标记。<br>
 *         判据：<i>移除原因 / 标记位是否被外力设置</i>。</td>
 *   </tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.FieldWard}</td>
 *     <td>物品冷却与属性值不该被外力清零或压低。<br>
 *         判据：<i>基线快照 vs 当前值</i>。</td>
 *   </tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.KickWard}</td>
 *     <td>玩家的连接不该由第三方断开（关服与主动退出除外）。<br>
 *         判据：<i>断开来源</i>。</td>
 *   </tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.InfinityStrike}</td>
 *     <td>「打死」只碰血量语义，不碰实体存在性。<br>
 *         判据：<i>上限归零 + 当前血量归零 + 治疗抑制</i>。</td>
 *   </tr>
 *   <tr>
 *     <td>{@link committee.nova.mods.avaritia.ward.KillSettlement}</td>
 *     <td>不走原版攻击管线的击杀，也必须让系统知道并如实掉落。<br>
 *         判据：<i>目标自己是否声明「不使用默认掉落」</i>。</td>
 *   </tr>
 * </table>
 *
 * <h2>功能兼容层</h2>
 *
 * <p>目前只有一处：{@link committee.nova.mods.avaritia.ward.MaidCompat}。
 * 它需要读女仆模组的护甲能力数据，所以必须知道对方的类型——这是正当的，
 * 也是不可省略的。给女仆上防护全靠它。</p>
 *
 * <h2>历史遗留</h2>
 *
 * <p>早期为对抗特定模组的「清除 / 攻击序列」写过两组定向 Mixin，属于攻防层的
 * 定向实现，不符合上面的规则。它们现在仍然工作，但后续应逐步收敛到
 * {@link committee.nova.mods.avaritia.ward.ErasureWard} 与
 * {@link committee.nova.mods.avaritia.ward.IdentityWard} 的通用判据上，
 * 然后连同文件名一起移除。</p>
 *
 * <h2>开关</h2>
 *
 * <p>全部开关的优先级：</p>
 * <pre>
 * -Davaritia.ward.&lt;key&gt;=false   （JVM 参数，最高，便于临时对照）
 *   &gt; config/avaritia-common.toml 的 [ward_switch] 节（游戏内 GUI 可改）
 *     &gt; 代码默认值
 * </pre>
 * <p>配置加载完成后由
 * {@code committee.nova.mods.avaritia.init.handler.WardConfigSync}
 * 调 {@link committee.nova.mods.avaritia.ward.InfinityWard#refresh()} 刷新。</p>
 */
package committee.nova.mods.avaritia.ward;
