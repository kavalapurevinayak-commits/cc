const state = {
    cluster: null,
    workloads: [],
    selectedApp: null
};

const PRESETS = {
    'ha-web': { appName: 'payment-api', replicas: 3, quorum: 1, cpu: 150, mem: 128, sla: '0.9995', rw: 0.70, lw: 0.15, bw: 0.15 },
    'quorum-db': { appName: 'ledger-raft', replicas: 5, quorum: 3, cpu: 200, mem: 256, sla: '0.9999', rw: 0.80, lw: 0.10, bw: 0.10 },
    'edge-lowlat': { appName: 'edge-gateway', replicas: 3, quorum: 1, cpu: 100, mem: 128, sla: '0.999', rw: 0.40, lw: 0.45, bw: 0.15 }
};

async function api(url, method = 'GET', body = null) {
    const opts = { method, headers: { 'Content-Type': 'application/json' } };
    if (body !== null) opts.body = JSON.stringify(body);
    const res = await fetch(url, opts);
    if (!res.ok) {
        const text = await res.text();
        throw new Error(text || `HTTP ${res.status}`);
    }
    return res.json();
}

function showToast(msg) {
    const el = document.getElementById('toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(el._timer);
    el._timer = setTimeout(() => el.classList.add('hidden'), 3200);
}

async function refreshAll() {
    try {
        const [cluster, workloads] = await Promise.all([
            api('/api/cluster/status'),
            api('/api/workloads')
        ]);
        state.cluster = cluster;
        state.workloads = workloads;
        if (!state.selectedApp && workloads.length > 0) {
            state.selectedApp = workloads[0].appName;
        } else if (state.selectedApp && !workloads.some(w => w.appName === state.selectedApp)) {
            state.selectedApp = workloads.length > 0 ? workloads[0].appName : null;
        }
        renderHeaderAndKpis();
        renderChaosTargets();
        renderActiveFailures();
        renderTopology();
        renderComparison();
        renderPodsTable();
    } catch (err) {
        console.error('Refresh error:', err);
    }
}

function renderHeaderAndKpis() {
    const c = state.cluster;
    const modeBadge = document.getElementById('clusterModeBadge');
    if (c.liveKubernetes) {
        modeBadge.textContent = 'LIVE KUBERNETES';
        modeBadge.className = 'badge badge-live';
    } else {
        modeBadge.textContent = 'SIMULATION MODE';
        modeBadge.className = 'badge badge-sim';
    }

    const healthBadge = document.getElementById('clusterHealthBadge');
    healthBadge.textContent = `${c.healthyNodes} / ${c.totalNodes} Nodes Ready`;
    healthBadge.className = c.healthyNodes === c.totalNodes ? 'badge badge-info' : 'badge badge-danger';

    const pods = c.pods || [];
    const running = pods.filter(p => p.alive).length;
    const down = pods.length - running;
    document.getElementById('kpiPodsCount').textContent = pods.length;
    document.getElementById('kpiPodsRunning').textContent = `${running} Running / ${down} Down`;

    const faults = c.activeFailures || [];
    document.getElementById('kpiFaultsCount').textContent = faults.length;
    document.getElementById('kpiFaultsList').textContent = faults.length === 0
        ? 'All fault domains healthy'
        : faults.map(f => `${f.scope}:${f.target}`).join(', ');

    const activeReport = state.workloads.find(w => w.appName === state.selectedApp) || state.workloads[0];
    if (activeReport && activeReport.riskAwareResult) {
        const ra = activeReport.riskAwareResult;
        document.getElementById('kpiAvailability').textContent = `${(ra.availability * 100).toFixed(4)}%`;
        document.getElementById('kpiSlaStatus').textContent = ra.meetsSla
            ? `Meets SLA (${(activeReport.spec.slaTargetAvailability * 100).toFixed(2)}%)`
            : `Below SLA target`;
        document.getElementById('kpiRiskReduction').textContent = `${activeReport.riskReductionPercent.toFixed(1)}%`;
    } else {
        document.getElementById('kpiAvailability').textContent = '—';
        document.getElementById('kpiSlaStatus').textContent = 'Deploy a workload to evaluate';
        document.getElementById('kpiRiskReduction').textContent = '—';
    }
}

function renderChaosTargets() {
    if (!state.cluster) return;
    const scope = document.getElementById('chaosScope').value;
    const select = document.getElementById('chaosTarget');
    const prev = select.value;
    const nodes = state.cluster.nodes || [];

    let options = [];
    if (scope === 'ZONE') {
        options = [...new Set(nodes.map(n => n.zone))].map(z => ({ value: z, label: z }));
    } else if (scope === 'RACK') {
        options = [...new Set(nodes.map(n => n.rack))].map(r => {
            const z = nodes.find(n => n.rack === r)?.zone || '';
            return { value: r, label: `${r} (${z})` };
        });
    } else {
        options = nodes.map(n => ({ value: n.name, label: `${n.alias} (${n.zone}/${n.rack})` }));
    }

    select.innerHTML = options.map(o => `<option value="${o.value}">${o.label}</option>`).join('');
    if (options.some(o => o.value === prev)) select.value = prev;
}

function renderActiveFailures() {
    const box = document.getElementById('activeFailuresBox');
    const faults = state.cluster?.activeFailures || [];
    if (faults.length === 0) {
        box.innerHTML = '';
        return;
    }
    box.innerHTML = faults.map(f => `
        <div class="failure-pill">
            <span><strong>${f.scope}</strong>: ${f.target}</span>
            <button class="btn btn-xs btn-success-ghost" onclick="recoverFault('${f.scope}', '${f.target}')">Recover</button>
        </div>
    `).join('');
}

function renderTopology() {
    const grid = document.getElementById('topologyGrid');
    const nodes = state.cluster?.nodes || [];
    const pods = state.cluster?.pods || [];
    const faults = state.cluster?.activeFailures || [];

    // Group by zone -> rack
    const byZone = {};
    for (const n of nodes) {
        byZone[n.zone] = byZone[n.zone] || {};
        byZone[n.zone][n.rack] = byZone[n.zone][n.rack] || [];
        byZone[n.zone][n.rack].push(n);
    }

    grid.innerHTML = Object.entries(byZone).map(([zone, racks]) => {
        const zoneFailed = faults.some(f => f.scope === 'ZONE' && f.target === zone);
        const racksHtml = Object.entries(racks).map(([rack, rackNodes]) => {
            const rackFailed = faults.some(f => f.scope === 'RACK' && f.target === rack);
            const nodesHtml = rackNodes.map(n => {
                const nodePods = pods.filter(p => p.nodeName === n.name);
                const cpuPct = n.cpuCapacityMillicores > 0
                    ? Math.round((n.cpuUsedMillicores / n.cpuCapacityMillicores) * 100)
                    : 0;
                const riskPct = (n.effectiveFailureProb * 100).toFixed(1);
                const podsHtml = nodePods.map(p => {
                    const cls = !p.alive ? 'pod-down'
                        : p.strategy === 'RISK_AWARE' ? 'pod-ra' : 'pod-naive';
                    const shortLabel = p.strategy === 'RISK_AWARE' ? 'RA' : 'NV';
                    return `<span class="pod-pill ${cls}" title="${p.podName} (${p.status})">[${shortLabel}] ${p.podName}</span>`;
                }).join('');

                const actionBtn = n.healthy
                    ? `<button class="btn btn-xs btn-danger-ghost" onclick="injectFault('NODE', '${n.name}')">Kill</button>`
                    : `<button class="btn btn-xs btn-success-ghost" onclick="recoverFault('NODE', '${n.name}')">Recover</button>`;
                const tierClass = n.hardwareTier === 'legacy' ? 'tier-legacy' : (n.hardwareTier === 'enterprise' ? 'tier-enterprise' : '');

                return `
                    <div class="node-card ${n.healthy ? '' : 'node-down'}">
                        <div class="node-top">
                            <span class="node-name mono">${n.alias}</span>
                            <div class="node-badges">
                                <span class="risk-pill ${tierClass}">${n.hardwareTier} · ${riskPct}%</span>
                                ${actionBtn}
                            </div>
                        </div>
                        <div class="node-meta">
                            <span>CPU ${n.cpuUsedMillicores}m / ${n.cpuCapacityMillicores}m (${cpuPct}%)</span>
                            <span class="${n.healthy ? 'text-emerald' : 'text-rose'}">${n.healthy ? 'Ready' : (n.faultReason || 'Down')}</span>
                        </div>
                        <div class="bar-track"><div class="bar-fill" style="width:${Math.min(100, cpuPct)}%"></div></div>
                        <div class="pod-pills">${podsHtml || '<span class="muted" style="font-size:0.74rem;">Idle — no workload pods</span>'}</div>
                    </div>
                `;
            }).join('');

            const rackBtn = rackFailed
                ? `<button class="btn btn-xs btn-success-ghost" onclick="recoverFault('RACK', '${rack}')">Recover Rack</button>`
                : `<button class="btn btn-xs btn-danger-ghost" onclick="injectFault('RACK', '${rack}')">Kill Rack</button>`;

            return `
                <div class="rack-box ${rackFailed ? 'domain-down' : ''}">
                    <div class="rack-header">
                        <span class="rack-title mono">${rack} · ${rackNodes[0]?.powerDomain || 'pdu'}</span>
                        ${rackBtn}
                    </div>
                    ${nodesHtml}
                </div>
            `;
        }).join('');

        const zoneBtn = zoneFailed
            ? `<button class="btn btn-xs btn-success-ghost" onclick="recoverFault('ZONE', '${zone}')">Recover AZ</button>`
            : `<button class="btn btn-xs btn-danger-ghost" onclick="injectFault('ZONE', '${zone}')">Kill AZ</button>`;

        return `
            <div class="az-box ${zoneFailed ? 'domain-down' : ''}">
                <div class="az-header">
                    <span class="az-title">${zone}</span>
                    ${zoneBtn}
                </div>
                ${racksHtml}
            </div>
        `;
    }).join('');
}

function renderComparison() {
    const tabsEl = document.getElementById('workloadTabs');
    const emptyEl = document.getElementById('comparisonEmpty');
    const contentEl = document.getElementById('comparisonContent');

    if (state.workloads.length === 0) {
        tabsEl.innerHTML = '';
        emptyEl.classList.remove('hidden');
        contentEl.classList.add('hidden');
        return;
    }

    tabsEl.innerHTML = state.workloads.map(w => `
        <button class="tab-btn ${w.appName === state.selectedApp ? 'active' : ''}"
                onclick="selectApp('${w.appName}')">${w.appName}</button>
    `).join('');

    const report = state.workloads.find(w => w.appName === state.selectedApp) || state.workloads[0];
    emptyEl.classList.add('hidden');
    contentEl.classList.remove('hidden');

    document.getElementById('selectedAppLabel').textContent = `${report.appName} (k=${report.spec.replicas}, q=${report.spec.quorum})`;
    const modeTag = document.getElementById('selectedModeTag');
    modeTag.textContent = report.liveK8sApplied ? 'Applied to Kubernetes' : 'Simulated Comparison';
    modeTag.className = report.liveK8sApplied ? 'badge badge-live' : 'badge badge-sim';

    const strategies = [
        { title: 'Naive Bin-Pack', data: report.naiveResult, winner: false },
        { title: 'Basic Anti-Affinity', data: report.antiAffinityResult, winner: false },
        { title: 'Risk-Aware HA', data: report.riskAwareResult, winner: true }
    ];

    document.getElementById('strategyCards').innerHTML = strategies.map(({ title, data, winner }) => {
        const availStr = `${(data.availability * 100).toFixed(4)}%`;
        const failStr = `${(data.jointFailureProbability * 100).toFixed(4)}%`;
        const slaBadge = data.meetsSla
            ? '<span class="badge badge-live">SLA Met</span>'
            : '<span class="badge badge-danger">SLA Violated</span>';
        const quorumClass = data.quorumMet ? 'text-emerald' : 'text-rose';

        return `
            <div class="strategy-card ${winner ? 'winner' : ''}">
                <div class="strategy-card-head">
                    <h4>${title}</h4>
                    ${slaBadge}
                </div>
                <div class="metric-row"><span>Availability</span><strong>${availStr}</strong></div>
                <div class="metric-row"><span>Joint Failure Prob</span><strong>${failStr}</strong></div>
                <div class="metric-row"><span>Live Surviving / Quorum</span><strong class="${quorumClass}">${data.survivingReplicas}/${data.placedReplicas} (q=${data.requiredQuorum})</strong></div>
                <div class="metric-row"><span>Spread (AZ / Rack / Node)</span><strong>${data.distinctZones} / ${data.distinctRacks} / ${data.distinctNodes}</strong></div>
                <div class="metric-row"><span>Correlated Overlap</span><strong>${(data.correlatedOverlapScore * 100).toFixed(0)}%</strong></div>
                <div class="metric-row"><span>Est. Inter-Replica Latency</span><strong>${data.estimatedLatencyMs.toFixed(1)} ms</strong></div>
            </div>
        `;
    }).join('');

    renderRiskChart(strategies);

    const trace = report.riskAwareResult.decisionTrace || [];
    document.getElementById('decisionTraceList').innerHTML = trace.map(line => `<li>${line}</li>`).join('');
}

function renderRiskChart(strategies) {
    const container = document.getElementById('riskChartSvg');
    const maxFail = Math.max(0.0001, ...strategies.map(s => s.data.jointFailureProbability * 100));
    const colors = ['#f59e0b', '#06b6d4', '#10b981'];

    const bars = strategies.map((s, i) => {
        const pct = s.data.jointFailureProbability * 100;
        const barW = Math.max(4, (pct / maxFail) * 230);
        const y = 16 + i * 44;
        return `
            <text x="0" y="${y + 12}" fill="#cbd5e1" font-size="11" font-weight="600">${s.title}</text>
            <rect x="135" y="${y}" width="${barW}" height="18" rx="4" fill="${colors[i]}"/>
            <text x="${142 + barW}" y="${y + 13}" fill="#e2e8f0" font-size="11">${pct.toFixed(4)}%</text>
        `;
    }).join('');

    container.innerHTML = `<svg width="100%" viewBox="0 0 460 150">${bars}</svg>`;
}

function renderPodsTable() {
    const pods = state.cluster?.pods || [];
    document.getElementById('podTableCount').textContent = `${pods.length} pods`;
    const tbody = document.getElementById('podsTableBody');
    if (pods.length === 0) {
        tbody.innerHTML = '<tr><td colspan="6" class="text-center muted">No active workload pods</td></tr>';
        return;
    }
    tbody.innerHTML = pods.map(p => {
        const stratBadge = p.strategy === 'RISK_AWARE'
            ? '<span class="badge badge-live">risk-aware</span>'
            : '<span class="badge badge-sim">naive</span>';
        const statusClass = p.alive ? 'text-emerald' : 'text-rose';
        return `
            <tr>
                <td><code>${p.podName}</code></td>
                <td>${p.appName}</td>
                <td>${stratBadge}</td>
                <td>${p.nodeAlias}</td>
                <td>${p.zone} / ${p.rack}</td>
                <td class="${statusClass}"><strong>${p.status}</strong></td>
            </tr>
        `;
    }).join('');
}

// Actions
window.selectApp = (appName) => {
    state.selectedApp = appName;
    renderHeaderAndKpis();
    renderComparison();
};

window.injectFault = async (scope, target) => {
    try {
        await api('/api/chaos/inject', 'POST', { scope, target });
        showToast(`Injected ${scope} outage on ${target}`);
        await refreshAll();
    } catch (e) {
        showToast(`Error: ${e.message}`);
    }
};

window.recoverFault = async (scope, target) => {
    try {
        await api('/api/chaos/recover', 'POST', { scope, target });
        showToast(`Recovered ${scope} ${target}`);
        await refreshAll();
    } catch (e) {
        showToast(`Error: ${e.message}`);
    }
};

document.querySelectorAll('.chip[data-preset]').forEach(btn => {
    btn.addEventListener('click', () => {
        const p = PRESETS[btn.dataset.preset];
        if (!p) return;
        document.getElementById('appName').value = p.appName;
        document.getElementById('replicas').value = p.replicas;
        document.getElementById('quorum').value = p.quorum;
        document.getElementById('cpuReq').value = p.cpu;
        document.getElementById('memReq').value = p.mem;
        document.getElementById('slaTarget').value = p.sla;
        document.getElementById('riskWeight').value = p.rw;
        document.getElementById('latencyWeight').value = p.lw;
        document.getElementById('balanceWeight').value = p.bw;
        updateSliderLabels();
    });
});

function updateSliderLabels() {
    document.getElementById('riskWeightVal').textContent = Number(document.getElementById('riskWeight').value).toFixed(2);
    document.getElementById('latencyWeightVal').textContent = Number(document.getElementById('latencyWeight').value).toFixed(2);
    document.getElementById('balanceWeightVal').textContent = Number(document.getElementById('balanceWeight').value).toFixed(2);
}
['riskWeight', 'latencyWeight', 'balanceWeight'].forEach(id => {
    document.getElementById(id).addEventListener('input', updateSliderLabels);
});

document.getElementById('chaosScope').addEventListener('change', renderChaosTargets);

document.getElementById('deployForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    const btn = document.getElementById('btnDeploy');
    btn.disabled = true;
    btn.textContent = 'Optimizing & Scheduling...';
    try {
        const payload = {
            appName: document.getElementById('appName').value,
            replicas: Number(document.getElementById('replicas').value),
            quorum: Number(document.getElementById('quorum').value),
            cpuRequestMillicores: Number(document.getElementById('cpuReq').value),
            memoryRequestMb: Number(document.getElementById('memReq').value),
            slaTargetAvailability: Number(document.getElementById('slaTarget').value),
            riskWeight: Number(document.getElementById('riskWeight').value),
            latencyWeight: Number(document.getElementById('latencyWeight').value),
            balanceWeight: Number(document.getElementById('balanceWeight').value),
            deployToKubernetes: document.getElementById('deployToK8s').checked
        };
        const report = await api('/api/workloads/deploy', 'POST', payload);
        state.selectedApp = report.appName;
        showToast(`Deployed ${report.appName}: Risk reduced by ${report.riskReductionPercent.toFixed(1)}%`);
        await refreshAll();
    } catch (err) {
        showToast(`Deploy failed: ${err.message}`);
    } finally {
        btn.disabled = false;
        btn.textContent = 'Run Optimization & Deploy Workload';
    }
});

document.getElementById('btnInjectChaos').addEventListener('click', () => {
    const scope = document.getElementById('chaosScope').value;
    const target = document.getElementById('chaosTarget').value;
    if (target) injectFault(scope, target);
});

document.getElementById('btnRecoverAll').addEventListener('click', () => recoverFault('ALL', ''));

document.getElementById('btnHealWorkload').addEventListener('click', async () => {
    if (!state.selectedApp) return;
    try {
        await api(`/api/workloads/${state.selectedApp}/heal`, 'POST');
        showToast(`Self-healed Risk-Aware replicas for ${state.selectedApp}`);
        await refreshAll();
    } catch (e) {
        showToast(`Heal failed: ${e.message}`);
    }
});

document.getElementById('btnDeleteWorkload').addEventListener('click', async () => {
    if (!state.selectedApp) return;
    try {
        await api(`/api/workloads/${state.selectedApp}`, 'DELETE');
        showToast(`Deleted workload ${state.selectedApp}`);
        await refreshAll();
    } catch (e) {
        showToast(`Delete failed: ${e.message}`);
    }
});

document.getElementById('btnReconnect').addEventListener('click', async () => {
    try {
        const res = await api('/api/cluster/reconnect', 'POST');
        showToast(`Cluster mode: ${res.mode}`);
        await refreshAll();
    } catch (e) {
        showToast(`Reconnect failed: ${e.message}`);
    }
});

document.getElementById('btnReset').addEventListener('click', async () => {
    try {
        await api('/api/cluster/reset', 'POST');
        showToast('Cluster reset complete');
        await refreshAll();
    } catch (e) {
        showToast(`Reset failed: ${e.message}`);
    }
});

refreshAll();
setInterval(refreshAll, 5000);
