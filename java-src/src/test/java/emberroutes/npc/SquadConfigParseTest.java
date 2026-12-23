package emberroutes.npc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 小队配置枚举解析回归：桥接层以 {@code fromString(raw, null)} 判定输入是否合法，
 * 解析失败必须返回调用方给的 fallback（null），不能兜底成默认值——
 * 否则损坏/拼错的 ROE 会静默变成 FREE_FIRE（停火变开火）、
 * 损坏的驻守模式会静默变成 FOLLOW 并清掉锚点。
 */
class SquadConfigParseTest {

    @Test
    void invalidRoeReturnsNullFallbackInsteadOfFreeFire() {
        assertNull(RulesOfEngagement.fromString("HOLD", null));
        assertNull(RulesOfEngagement.fromString("hold-fire", null));
        assertNull(RulesOfEngagement.fromString("", null));
        assertNull(RulesOfEngagement.fromString(null, null));
    }

    @Test
    void invalidOrderModeReturnsNullFallbackInsteadOfFollow() {
        assertNull(SquadTacticalConfig.OrderMode.fromString("HOLD", null));
        assertNull(SquadTacticalConfig.OrderMode.fromString("", null));
        assertNull(SquadTacticalConfig.OrderMode.fromString(null, null));
    }

    @Test
    void invalidFormationAndSpacingReturnNullFallback() {
        assertNull(FormationType.fromString("DIAMOND", null));
        assertNull(FormationType.fromString(null, null));
        assertNull(FormationSpacing.fromString("HUGE", null));
        assertNull(FormationSpacing.fromString("", null));
    }

    @Test
    void explicitFallbackIsPreserved() {
        assertEquals(RulesOfEngagement.HOLD_FIRE,
                RulesOfEngagement.fromString("garbage", RulesOfEngagement.HOLD_FIRE));
        assertEquals(SquadTacticalConfig.OrderMode.HOLD_POSITION,
                SquadTacticalConfig.OrderMode.fromString(null, SquadTacticalConfig.OrderMode.HOLD_POSITION));
    }

    @Test
    void validValuesParseUnchanged() {
        assertEquals(RulesOfEngagement.HOLD_FIRE, RulesOfEngagement.fromString(" hold_fire ", null));
        assertEquals(RulesOfEngagement.RETURN_FIRE, RulesOfEngagement.fromString("RETURN_FIRE", null));
        assertEquals(SquadTacticalConfig.OrderMode.HOLD_POSITION,
                SquadTacticalConfig.OrderMode.fromString("hold_position", null));
        assertEquals(FormationType.WEDGE, FormationType.fromString("WEDGE", null));
        assertEquals(FormationSpacing.STANDARD, FormationSpacing.fromString("standard", null));
    }
}
