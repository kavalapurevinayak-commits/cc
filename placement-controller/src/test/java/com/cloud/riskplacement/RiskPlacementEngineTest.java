package com.cloud.riskplacement;

import com.cloud.riskplacement.model.ClusterNode;
import com.cloud.riskplacement.model.ComparisonReport;
import com.cloud.riskplacement.model.FailureEvent;
import com.cloud.riskplacement.model.PlacementResult;
import com.cloud.riskplacement.model.WorkloadSpec;
import com.cloud.riskplacement.service.KubernetesClusterService;
import com.cloud.riskplacement.service.PlacementEngineService;
import com.cloud.riskplacement.service.RiskModelService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RiskPlacementEngineTest {

    @Test
    void riskAwareOutperformsNaiveInCorrelatedAvailabilityAndSpread() {
        RiskModelService riskModel = new RiskModelService();
        KubernetesClusterService clusterService = new KubernetesClusterService(null, riskModel);
        clusterService.init();
        PlacementEngineService engine = new PlacementEngineService(riskModel, clusterService);

        WorkloadSpec spec = new WorkloadSpec();
        spec.setAppName("checkout-ha");
        spec.setReplicas(3);
        spec.setQuorum(1);
        spec.setDeployToKubernetes(false);

        ComparisonReport report = engine.deployComparison(spec);
        PlacementResult naive = report.getNaiveResult();
        PlacementResult riskAware = report.getRiskAwareResult();

        assertEquals(3, naive.getPlacedReplicas());
        assertEquals(3, riskAware.getPlacedReplicas());
        assertTrue(riskAware.getAvailability() > naive.getAvailability(),
                "Risk-aware placement must achieve higher availability than naive bin-packing");
        assertTrue(riskAware.getDistinctZones() > naive.getDistinctZones(),
                "Risk-aware placement should spread replicas across more Availability Zones");
        assertEquals(3, riskAware.getDistinctZones());
        assertEquals(3, riskAware.getDistinctRacks());
        assertTrue(report.getRiskReductionPercent() > 50.0);
    }

    @Test
    void riskAwareSurvivesSingleRackOutageWhileNaiveFails() {
        RiskModelService riskModel = new RiskModelService();
        KubernetesClusterService clusterService = new KubernetesClusterService(null, riskModel);
        clusterService.init();
        PlacementEngineService engine = new PlacementEngineService(riskModel, clusterService);

        WorkloadSpec spec = new WorkloadSpec();
        spec.setAppName("orders-db");
        spec.setReplicas(3);
        spec.setQuorum(1);
        spec.setDeployToKubernetes(false);

        ComparisonReport initial = engine.deployComparison(spec);
        String naiveRack = initial.getNaiveResult().getReplicas().get(0).getRack();
        assertEquals(1, initial.getNaiveResult().getDistinctRacks(),
                "Naive bin-pack co-locates all replicas in one rack");

        // Inject correlated outage on the rack where Naive co-located its replicas
        clusterService.injectFailure(FailureEvent.Scope.RACK, naiveRack);

        List<ComparisonReport> reports = engine.getAllWorkloads();
        assertEquals(1, reports.size());
        ComparisonReport afterOutage = reports.get(0);

        assertEquals(0, afterOutage.getNaiveResult().getSurvivingReplicas());
        assertFalse(afterOutage.getNaiveResult().isQuorumMet());

        assertTrue(afterOutage.getRiskAwareResult().getSurvivingReplicas() >= 2);
        assertTrue(afterOutage.getRiskAwareResult().isQuorumMet());
    }

    @Test
    void exactRiskModelPenalizesSharedFaultDomains() {
        RiskModelService riskModel = new RiskModelService();
        ClusterNode n1 = new ClusterNode("n1", "n1", "az-1", "rack-a", "pdu-1", "enterprise", 0.01, 2000, 4096);
        ClusterNode n2 = new ClusterNode("n2", "n2", "az-1", "rack-a", "pdu-1", "enterprise", 0.01, 2000, 4096);
        ClusterNode n3 = new ClusterNode("n3", "n3", "az-2", "rack-b", "pdu-2", "enterprise", 0.01, 2000, 4096);

        double sameRackFail = riskModel.computeJointFailureProbability(List.of(n1, n2), 1);
        double diffZoneFail = riskModel.computeJointFailureProbability(List.of(n1, n3), 1);

        assertTrue(diffZoneFail < sameRackFail,
                "Cross-AZ placement must have lower joint failure probability than same-rack placement");
    }
}
