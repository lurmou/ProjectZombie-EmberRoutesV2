local Geometry = require "EmberRoutes/Settlement/SettlementGeometry"
local Kernel = require "EmberRoutes/Kernel"

local SettlementStore = {}

local MODDATA_KEY = "EmberRoutes.Settlements"
local listeners = {}

-- ModData 是跨版本/跨存档的持久状态，读到的内容不保证满足当前不变量
-- （旧版本、部分写入、手工改档都可能留下坏形态）。getRoot 在每次访问时
-- 做幂等修复：ID 分配器不得与已有记录撞号、order 与 settlements 必须
-- 互相一致，否则新建会静默覆盖旧据点、孤儿记录对列表与重叠检查不可见。
-- 序号上限取 double 精确整数界：超过后 +1 不再变化，必然撞号。
local MAX_SEQ = 9007199254740991

local function seqOfId(id)
    if type(id) ~= "string" then return nil end
    local digits = string.match(id, "^S(%d+)$")
    if not digits then return nil end
    return tonumber(digits)
end

local function repairRoot(root)
    if type(root.settlements) ~= "table" then root.settlements = {} end
    if type(root.order) ~= "table" then root.order = {} end

    -- 非表记录直接丢弃（更新路径对它赋值会崩）；非字符串键尝试按
    -- record.id 重新挂键，救不回的丢弃；record.id 以键为准。
    local rekey = {}
    local maxSeq = 0
    for id, record in pairs(root.settlements) do
        if type(record) ~= "table" then
            root.settlements[id] = nil
        elseif type(id) ~= "string" then
            if type(record.id) == "string" and root.settlements[record.id] == nil then
                rekey[#rekey + 1] = { from = id, to = record.id, record = record }
            else
                root.settlements[id] = nil
            end
        end
    end
    for i = 1, #rekey do
        root.settlements[rekey[i].from] = nil
        if root.settlements[rekey[i].to] == nil then
            root.settlements[rekey[i].to] = rekey[i].record
        end
    end
    for id, record in pairs(root.settlements) do
        record.id = id
        if type(record.name) ~= "string" or record.name == "" then
            local seq = seqOfId(id)
            record.name = seq and ("Settlement #" .. tostring(seq)) or ("Settlement " .. id)
        end
        local seq = seqOfId(id)
        if seq and seq <= MAX_SEQ and seq > maxSeq then maxSeq = seq end
    end

    -- order 去重、去悬空；不在 order 中的记录按序号补回末尾，
    -- 否则它对 list/findOverlappingSettlement/reconcile 全部不可见。
    local seen = {}
    local order = {}
    for i = 1, #root.order do
        local id = root.order[i]
        if type(id) == "string" and root.settlements[id] and not seen[id] then
            seen[id] = true
            order[#order + 1] = id
        end
    end
    local orphans = {}
    for id in pairs(root.settlements) do
        if not seen[id] then orphans[#orphans + 1] = id end
    end
    if #orphans > 0 then
        table.sort(orphans, function(a, b)
            local sa, sb = seqOfId(a), seqOfId(b)
            if sa and sb and sa ~= sb then return sa < sb end
            if sa and not sb then return true end
            if sb and not sa then return false end
            return a < b
        end)
        for i = 1, #orphans do
            order[#order + 1] = orphans[i]
        end
    end
    root.order = order

    -- nextSeq 必须是大于全部已有序号的整数：重置/NaN/无穷/小数/超精确界
    -- 都会让新建撞号覆盖旧记录（或生成 S1.5/Snan 之类不可解析的 ID）。
    -- 有限小数保留量级取整，避免无谓复用已删除记录的序号。
    local ns = root.nextSeq
    if type(ns) ~= "number" or ns ~= ns or ns == math.huge or ns == -math.huge or ns > MAX_SEQ then
        ns = maxSeq + 1
    else
        ns = math.floor(ns)
        if ns <= maxSeq then ns = maxSeq + 1 end
    end
    root.nextSeq = ns
    return root
end

local function getRoot()
    return repairRoot(ModData.getOrCreate(MODDATA_KEY))
end

local function notifyChanged()
    if #listeners == 0 then return end
    local snap = {}
    for i = 1, #listeners do
        snap[i] = listeners[i]
    end
    for i = 1, #snap do
        local entry = snap[i]
        if entry.active and entry.fn then
            entry.fn()
        end
    end
end

function SettlementStore.onChanged(fn)
    if type(fn) ~= "function" then
        return function() end
    end
    local entry = { fn = fn, active = true }
    listeners[#listeners + 1] = entry
    return function()
        if not entry.active then return end
        entry.active = false
        for i = #listeners, 1, -1 do
            if listeners[i] == entry then
                table.remove(listeners, i)
                break
            end
        end
    end
end

function SettlementStore.toFlatRects(areas)
    local flat = {}
    if type(areas) == "table" then
        local idx = 1
        for i = 1, #areas do
            local r = areas[i]
            -- 只同步合法矩形：存档里的超大/小数/缺字段矩形若原样进 Java，
            -- syncSettlementAreas 会按 w*h 逐格扫描（无上限校验），可挂死；
            -- 缺字段还会留下空洞让后续矩形错位。合法性与 commit 同一标准。
            if r and Geometry.valid(r) then
                flat[idx] = r.x
                flat[idx + 1] = r.y
                flat[idx + 2] = r.w
                flat[idx + 3] = r.h
                idx = idx + 4
            end
        end
    end
    return flat
end

local function syncToJava(record)
    if EmberRoutesJava and record then
        local flat = SettlementStore.toFlatRects(record.areas)
        -- commit 已保证 <= MAX_AREAS；存档修复路径（reconcile）没有这道
        -- 门，同步量在此封顶，避免坏存档让 Java 扫描无界增长。
        local maxFlat = Geometry.MAX_AREAS * 4
        for i = #flat, maxFlat + 1, -1 do
            flat[i] = nil
        end
        EmberRoutesJava.syncSettlementAreas(record.id, flat)
    end
end

function SettlementStore.findOverlappingSettlement(areas, ignoreId)
    if type(areas) ~= "table" or #areas == 0 then return nil end
    local root = getRoot()
    for i = 1, #root.order do
        local sid = root.order[i]
        if sid ~= ignoreId then
            local s = root.settlements[sid]
            if s and type(s.areas) == "table" then
                for aIdx = 1, #areas do
                    local ra = areas[aIdx]
                    if Geometry.valid(ra) then
                        for bIdx = 1, #s.areas do
                            local rb = s.areas[bIdx]
                            if Geometry.valid(rb) and Geometry.overlap(ra, rb, 0) then
                                return s
                            end
                        end
                    end
                end
            end
        end
    end
    return nil
end

function SettlementStore.list()
    local root = getRoot()
    local out = {}
    for i = 1, #root.order do
        local s = root.settlements[root.order[i]]
        if s then out[#out + 1] = s end
    end
    return out
end

function SettlementStore.get(settlementId)
    if not settlementId then return nil end
    return getRoot().settlements[settlementId]
end

function SettlementStore.findSettlementAt(x, y)
    local root = getRoot()
    for i = 1, #root.order do
        local s = root.settlements[root.order[i]]
        if s and Geometry.insideAreas(s.areas, x, y) then
            return s
        end
    end
    return nil
end

--- 提交新建或更新据点领地（严格规约为互不重叠子矩形，并立即扫描领地内全楼层世界容器）。
function SettlementStore.commitSettlement(settlementId, name, areas)
    if type(areas) ~= "table" or #areas == 0 then
        return nil, "EMPTY_AREAS"
    end
    local compacted = Geometry.normalizeDisjoint(areas)
    if #compacted == 0 then
        return nil, "INVALID_BOUNDS"
    end
    if #compacted > Geometry.MAX_AREAS then
        return nil, "MAX_AREAS_EXCEEDED"
    end

    local root = getRoot()
    local record = settlementId and root.settlements[settlementId] or nil
    if settlementId and not record then
        -- 带 ID 是更新语义：记录已不存在（编辑期间被删）时报错，
        -- 不得静默当新建再分配一个 ID，让用户以为改的是原据点。
        return nil, "NOT_FOUND"
    end
    if SettlementStore.findOverlappingSettlement(compacted, settlementId) ~= nil then
        return nil, "TERRITORY_OVERLAP"
    end
    if record then
        if type(name) == "string" and name ~= "" then
            record.name = name
        end
        record.areas = compacted
    else
        local seq = root.nextSeq
        root.nextSeq = seq + 1
        local sid = "S" .. tostring(seq)
        local displayName = (type(name) == "string" and name ~= "") and name or ("Settlement #" .. tostring(seq))
        record = {
            id = sid,
            name = displayName,
            areas = compacted,
        }
        root.settlements[sid] = record
        root.order[#root.order + 1] = sid
    end

    syncToJava(record)
    notifyChanged()
    return record
end

function SettlementStore.createSettlement(name, x1, y1, x2, y2)
    local rect, err = Geometry.rectangle(x1, y1, x2, y2)
    if not rect then return nil, err end
    return SettlementStore.commitSettlement(nil, name, { rect })
end

function SettlementStore.expandTerritory(settlementId, x1, y1, x2, y2)
    local s = SettlementStore.get(settlementId)
    if not s then return nil, "NOT_FOUND" end
    local rect, err = Geometry.rectangle(x1, y1, x2, y2)
    if not rect then return nil, err end
    local nextAreas = Geometry.addToList(s.areas, rect)
    return SettlementStore.commitSettlement(settlementId, s.name, nextAreas)
end

function SettlementStore.trimTerritory(settlementId, x1, y1, x2, y2)
    local s = SettlementStore.get(settlementId)
    if not s then return nil, "NOT_FOUND" end
    local cutRect, err = Geometry.rectangle(x1, y1, x2, y2)
    if not cutRect then return nil, err end
    local nextAreas = Geometry.subtractFromList(s.areas, cutRect)
    if #nextAreas == 0 then
        return nil, "EMPTY_TERRITORY_USE_DELETE"
    end
    return SettlementStore.commitSettlement(settlementId, s.name, nextAreas)
end

function SettlementStore.deleteSettlement(settlementId)
    local root = getRoot()
    local s = root.settlements[settlementId]
    if not s then return false end

    if EmberRoutesJava then
        EmberRoutesJava.invalidateSettlementWarehouse(s.id)
        if EmberRoutesJava.clearSettlementNpcAssignments then
            EmberRoutesJava.clearSettlementNpcAssignments(s.id)
        end
    end

    root.settlements[settlementId] = nil
    for i = #root.order, 1, -1 do
        if root.order[i] == settlementId then
            table.remove(root.order, i)
        end
    end
    notifyChanged()
    return true
end

--- 读档/进游戏同步：仅清空仓储与领地渲染缓存（绝不波及 IsoNPC），重新挂载所有已存据点的全楼层世界容器。
function SettlementStore.reconcileAndMountAll()
    if not EmberRoutesJava then return end
    if EmberRoutesJava.resetWarehouse then
        EmberRoutesJava.resetWarehouse()
    end

    local root = getRoot()
    for i = 1, #root.order do
        local s = root.settlements[root.order[i]]
        if s and type(s.areas) == "table" and #s.areas > 0 then
            syncToJava(s)
        end
    end
    notifyChanged()
end

Kernel.exposeApi("settlements", SettlementStore)
Kernel.registerModule({
    id = "settlements",
    onModDataReady = function()
        getRoot()
    end,
})

return SettlementStore
