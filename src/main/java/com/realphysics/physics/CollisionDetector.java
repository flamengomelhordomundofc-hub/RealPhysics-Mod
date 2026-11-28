package com.realphysics.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Detector de colisoes 3D OBB vs OBB e OBB vs Mundo Voxel.
 * Utiliza Teorema dos Eixos Separadores (SAT 15 eixos) + recorte de poligonos
 * Sutherland-Hodgman para gerar multiplos pontos de contato (empilhamento e tombamento estaveis).
 */
public class CollisionDetector {

    public static final class Contact {
        public final RigidBody bodyA;
        public final RigidBody bodyB; // null quando colide com o terreno estatico
        public final Vector3d point = new Vector3d();
        public final Vector3d normal = new Vector3d(); // Aponta de B para A
        public double penetration;
        public double restitution;
        public double friction;

        public Contact(RigidBody a, RigidBody b, Vector3d point, Vector3d normal, double penetration, double restitution, double friction) {
            this.bodyA = a;
            this.bodyB = b;
            this.point.set(point);
            this.normal.set(normal);
            this.penetration = penetration;
            this.restitution = restitution;
            this.friction = friction;
        }
    }

    private static final class BoxView {
        final Vector3d center = new Vector3d();
        final Vector3d[] axes = new Vector3d[]{new Vector3d(), new Vector3d(), new Vector3d()};
        final double[] extents = new double[3];

        void setFromBody(RigidBody b) {
            center.set(b.position);
            axes[0].set(b.axisX);
            axes[1].set(b.axisY);
            axes[2].set(b.axisZ);
            extents[0] = b.halfExtents.x;
            extents[1] = b.halfExtents.y;
            extents[2] = b.halfExtents.z;
        }

        void setFromAabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            center.set(0.5 * (minX + maxX), 0.5 * (minY + maxY), 0.5 * (minZ + maxZ));
            axes[0].set(1, 0, 0);
            axes[1].set(0, 1, 0);
            axes[2].set(0, 0, 1);
            extents[0] = 0.5 * (maxX - minX);
            extents[1] = 0.5 * (maxY - minY);
            extents[2] = 0.5 * (maxZ - minZ);
        }
    }

    /**
     * Detecta todas as colisoes de um corpo rigido contra blocos solidos do mundo Minecraft
     * (incluindo blocos inteiros, lajes, escadas, muros e cercas).
     */
    public static void collideBodyWithWorld(Level level, RigidBody body, List<Contact> outContacts) {
        int minBx = (int) Math.floor(body.minX - 0.02);
        int maxBx = (int) Math.floor(body.maxX + 0.02);
        int minBy = (int) Math.floor(body.minY - 0.02);
        int maxBy = (int) Math.floor(body.maxY + 0.02);
        int minBz = (int) Math.floor(body.minZ - 0.02);
        int maxBz = (int) Math.floor(body.maxZ + 0.02);

        BoxView boxA = new BoxView();
        boxA.setFromBody(body);
        BoxView boxB = new BoxView();

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();

        for (int bx = minBx; bx <= maxBx; bx++) {
            for (int by = minBy; by <= maxBy; by++) {
                for (int bz = minBz; bz <= maxBz; bz++) {
                    pos.set(bx, by, bz);
                    if (!level.isLoaded(pos)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir() || !state.blocksMotion()) {
                        continue;
                    }

                    MaterialPhysics.Properties worldMat = MaterialPhysics.getProperties(state);
                    double restitution = Math.max(body.material.restitution, worldMat.restitution * 0.85);
                    double friction = Math.sqrt(body.material.dynamicFriction * worldMat.dynamicFriction);

                    // Caminho rapido sem alocacao para blocos cubicos inteiros
                    if (state.isCollisionShapeFullBlock(level, pos)) {
                        boxB.setFromAabb(bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0);

                        // Mascara de faces internas (evita travamentos em emendas de piso/parede planos)
                        int blockedMask = 0;
                        if (isFullSolid(level, neighborPos.set(bx + 1, by, bz))) blockedMask |= (1 << 0);
                        if (isFullSolid(level, neighborPos.set(bx - 1, by, bz))) blockedMask |= (1 << 1);
                        if (isFullSolid(level, neighborPos.set(bx, by + 1, bz))) blockedMask |= (1 << 2);
                        if (isFullSolid(level, neighborPos.set(bx, by - 1, bz))) blockedMask |= (1 << 3);
                        if (isFullSolid(level, neighborPos.set(bx, by, bz + 1))) blockedMask |= (1 << 4);
                        if (isFullSolid(level, neighborPos.set(bx, by, bz - 1))) blockedMask |= (1 << 5);

                        collideBoxes(boxA, boxB, body, null, blockedMask, restitution, friction, outContacts);
                    } else {
                        VoxelShape shape = state.getCollisionShape(level, pos);
                        if (shape.isEmpty()) {
                            continue;
                        }
                        List<AABB> aabbs = shape.toAabbs();
                        for (int i = 0; i < aabbs.size(); i++) {
                            AABB aabb = aabbs.get(i);
                            double wMinX = bx + aabb.minX;
                            double wMinY = by + aabb.minY;
                            double wMinZ = bz + aabb.minZ;
                            double wMaxX = bx + aabb.maxX;
                            double wMaxY = by + aabb.maxY;
                            double wMaxZ = bz + aabb.maxZ;

                            if (body.maxX < wMinX || body.minX > wMaxX
                                    || body.maxY < wMinY || body.minY > wMaxY
                                    || body.maxZ < wMinZ || body.minZ > wMaxZ) {
                                continue;
                            }
                            boxB.setFromAabb(wMinX, wMinY, wMinZ, wMaxX, wMaxY, wMaxZ);
                            collideBoxes(boxA, boxB, body, null, 0, restitution, friction, outContacts);
                        }
                    }
                }
            }
        }
    }

    /**
     * Detecta colisao OBB vs OBB entre dois blocos fisicos dinamicos.
     */
    public static void collideBodyWithBody(RigidBody a, RigidBody b, List<Contact> outContacts) {
        if (!a.overlapsAabb(b)) {
            return;
        }
        BoxView boxA = new BoxView();
        BoxView boxB = new BoxView();
        boxA.setFromBody(a);
        boxB.setFromBody(b);

        double restitution = Math.max(a.material.restitution, b.material.restitution);
        double friction = Math.sqrt(a.material.dynamicFriction * b.material.dynamicFriction);
        collideBoxes(boxA, boxB, a, b, 0, restitution, friction, outContacts);
    }

    private static boolean isFullSolid(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        BlockState s = level.getBlockState(pos);
        return !s.isAir() && s.isCollisionShapeFullBlock(level, pos);
    }

    private static void collideBoxes(
            BoxView a,
            BoxView b,
            RigidBody bodyA,
            RigidBody bodyB,
            int blockedBFaceMask,
            double restitution,
            double friction,
            List<Contact> outContacts
    ) {
        Vector3d toA = new Vector3d(a.center).sub(b.center);

        double minPen = Double.MAX_VALUE;
        int bestAxisIndex = -1;
        Vector3d bestAxis = new Vector3d();
        Vector3d candidate = new Vector3d();

        // 1. Eixos das faces de A (0..2)
        for (int i = 0; i < 3; i++) {
            double pen = testAxis(a, b, a.axes[i], toA);
            if (pen < 0.0) {
                return;
            }
            if (pen < minPen) {
                minPen = pen;
                bestAxisIndex = i;
                bestAxis.set(a.axes[i]);
            }
        }

        // 2. Eixos das faces de B (3..5) - com filtro anti-emenda interna para terreno
        for (int i = 0; i < 3; i++) {
            double pen = testAxis(a, b, b.axes[i], toA);
            if (pen < 0.0) {
                return;
            }
            boolean blocked = false;
            if (blockedBFaceMask != 0) {
                double dirSign = toA.dot(b.axes[i]);
                int bit = (i * 2) + (dirSign >= 0.0 ? 0 : 1);
                blocked = (blockedBFaceMask & (1 << bit)) != 0;
            }
            // Leve preferencia por faces do terreno quando o bloco repousa plano
            double weightedPen = pen * 0.995;
            if (!blocked && weightedPen < minPen) {
                minPen = pen;
                bestAxisIndex = 3 + i;
                bestAxis.set(b.axes[i]);
            }
        }

        // 3. Eixos aresta x aresta (6..14)
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                a.axes[i].cross(b.axes[j], candidate);
                double lenSq = candidate.lengthSquared();
                if (lenSq < 1e-6) {
                    continue;
                }
                candidate.mul(1.0 / Math.sqrt(lenSq));
                double pen = testAxis(a, b, candidate, toA);
                if (pen < 0.0) {
                    return;
                }
                // Evita trocar contato de face estavel por contato de aresta por diferenca microscopica
                if (pen * 1.035 < minPen) {
                    minPen = pen;
                    bestAxisIndex = 6 + i * 3 + j;
                    bestAxis.set(candidate);
                }
            }
        }

        if (bestAxisIndex < 0) {
            return;
        }

        // Garante que a normal sempre aponte de B para A
        if (toA.dot(bestAxis) < 0.0) {
            bestAxis.negate();
        }

        if (bestAxisIndex < 6) {
            generateFaceManifold(a, b, bestAxisIndex, bestAxis, bodyA, bodyB, restitution, friction, outContacts);
        } else {
            int edgeA = (bestAxisIndex - 6) / 3;
            int edgeB = (bestAxisIndex - 6) % 3;
            generateEdgeContact(a, b, edgeA, edgeB, bestAxis, minPen, bodyA, bodyB, restitution, friction, outContacts);
        }
    }

    private static double testAxis(BoxView a, BoxView b, Vector3d axis, Vector3d toA) {
        double projA = Math.abs(axis.dot(a.axes[0])) * a.extents[0]
                + Math.abs(axis.dot(a.axes[1])) * a.extents[1]
                + Math.abs(axis.dot(a.axes[2])) * a.extents[2];

        double projB = Math.abs(axis.dot(b.axes[0])) * b.extents[0]
                + Math.abs(axis.dot(b.axes[1])) * b.extents[1]
                + Math.abs(axis.dot(b.axes[2])) * b.extents[2];

        double dist = Math.abs(toA.dot(axis));
        return (projA + projB) - dist;
    }

    private static void generateFaceManifold(
            BoxView a,
            BoxView b,
            int bestAxisIndex,
            Vector3d normalBtoA,
            RigidBody bodyA,
            RigidBody bodyB,
            double restitution,
            double friction,
            List<Contact> outContacts
    ) {
        boolean refIsA = bestAxisIndex < 3;
        BoxView refBox = refIsA ? a : b;
        BoxView incBox = refIsA ? b : a;
        int refAxisIdx = refIsA ? bestAxisIndex : (bestAxisIndex - 3);

        // Normal externa da face de referencia (aponta PARA FORA da refBox em direcao a incBox)
        Vector3d refNormal = new Vector3d(normalBtoA);
        if (refIsA) {
            refNormal.negate();
        }

        Vector3d refFaceCenter = new Vector3d(refBox.center).fma(refBox.extents[refAxisIdx], refNormal);

        int sideIdx1 = (refAxisIdx + 1) % 3;
        int sideIdx2 = (refAxisIdx + 2) % 3;
        Vector3d sideAxis1 = refBox.axes[sideIdx1];
        Vector3d sideAxis2 = refBox.axes[sideIdx2];
        double sideExt1 = refBox.extents[sideIdx1];
        double sideExt2 = refBox.extents[sideIdx2];

        // Face incidente: face da incBox cuja normal e mais oposta a refNormal
        int incAxisIdx = 0;
        double minDot = Double.MAX_VALUE;
        double incSign = 1.0;
        for (int i = 0; i < 3; i++) {
            double d = incBox.axes[i].dot(refNormal);
            if (d < minDot) {
                minDot = d;
                incAxisIdx = i;
                incSign = 1.0;
            }
            if (-d < minDot) {
                minDot = -d;
                incAxisIdx = i;
                incSign = -1.0;
            }
        }

        int i1 = (incAxisIdx + 1) % 3;
        int i2 = (incAxisIdx + 2) % 3;

        Vector3d incCenter = new Vector3d(incBox.center)
                .fma(incSign * incBox.extents[incAxisIdx], incBox.axes[incAxisIdx]);

        Vector3d u = new Vector3d(incBox.axes[i1]).mul(incBox.extents[i1]);
        Vector3d v = new Vector3d(incBox.axes[i2]).mul(incBox.extents[i2]);

        List<Vector3d> poly = new ArrayList<>(8);
        poly.add(new Vector3d(incCenter).add(u).add(v));
        poly.add(new Vector3d(incCenter).sub(u).add(v));
        poly.add(new Vector3d(incCenter).sub(u).sub(v));
        poly.add(new Vector3d(incCenter).add(u).sub(v));

        // Recorta o poligono incidente contra os 4 planos laterais da face de referencia
        double refDot1 = refFaceCenter.dot(sideAxis1);
        double refDot2 = refFaceCenter.dot(sideAxis2);

        poly = clipPolygonAgainstPlane(poly, sideAxis1, refDot1 + sideExt1);
        if (poly.isEmpty()) return;
        poly = clipPolygonAgainstPlane(poly, new Vector3d(sideAxis1).negate(), -refDot1 + sideExt1);
        if (poly.isEmpty()) return;
        poly = clipPolygonAgainstPlane(poly, sideAxis2, refDot2 + sideExt2);
        if (poly.isEmpty()) return;
        poly = clipPolygonAgainstPlane(poly, new Vector3d(sideAxis2).negate(), -refDot2 + sideExt2);
        if (poly.isEmpty()) return;

        List<Contact> candidates = new ArrayList<>(poly.size());
        double refPlaneOffset = refFaceCenter.dot(refNormal);

        for (int k = 0; k < poly.size(); k++) {
            Vector3d pt = poly.get(k);
            double signedDist = pt.dot(refNormal) - refPlaneOffset;
            double pen = -signedDist;
            if (pen >= -0.002) {
                double clampedPen = Math.max(0.0, pen);
                // Projeta o ponto medio entre as duas superficies
                Vector3d contactPoint = new Vector3d(pt).fma(clampedPen * 0.5, refNormal);
                candidates.add(new Contact(bodyA, bodyB, contactPoint, normalBtoA, clampedPen, restitution, friction));
            }
        }

        if (candidates.size() <= 4) {
            outContacts.addAll(candidates);
        } else {
            reduceToFourContacts(candidates, outContacts);
        }
    }

    private static List<Vector3d> clipPolygonAgainstPlane(List<Vector3d> poly, Vector3d planeNormal, double planeLimit) {
        List<Vector3d> output = new ArrayList<>(poly.size() + 2);
        int count = poly.size();
        if (count == 0) {
            return output;
        }

        Vector3d prev = poly.get(count - 1);
        double prevDist = prev.dot(planeNormal) - planeLimit;

        for (int i = 0; i < count; i++) {
            Vector3d curr = poly.get(i);
            double currDist = curr.dot(planeNormal) - planeLimit;

            boolean prevInside = prevDist <= 1e-6;
            boolean currInside = currDist <= 1e-6;

            if (prevInside && currInside) {
                output.add(new Vector3d(curr));
            } else if (prevInside) {
                double t = prevDist / (prevDist - currDist);
                output.add(new Vector3d(prev).lerp(curr, t));
            } else if (currInside) {
                double t = prevDist / (prevDist - currDist);
                output.add(new Vector3d(prev).lerp(curr, t));
                output.add(new Vector3d(curr));
            }

            prev = curr;
            prevDist = currDist;
        }
        return output;
    }

    private static void reduceToFourContacts(List<Contact> candidates, List<Contact> out) {
        // 1. Ponto de maior penetracao
        int idx0 = 0;
        double maxPen = -1.0;
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).penetration > maxPen) {
                maxPen = candidates.get(i).penetration;
                idx0 = i;
            }
        }
        Contact c0 = candidates.get(idx0);

        // 2. Ponto mais distante de c0
        int idx1 = idx0;
        double maxDistSq = -1.0;
        for (int i = 0; i < candidates.size(); i++) {
            double d = candidates.get(i).point.distanceSquared(c0.point);
            if (d > maxDistSq) {
                maxDistSq = d;
                idx1 = i;
            }
        }
        Contact c1 = candidates.get(idx1);

        // 3. Ponto que maximiza a area do triangulo (c0, c1, c2)
        int idx2 = idx0;
        double maxAreaSq = -1.0;
        Vector3d e01 = new Vector3d(c1.point).sub(c0.point);
        Vector3d temp = new Vector3d();
        Vector3d cross = new Vector3d();
        for (int i = 0; i < candidates.size(); i++) {
            temp.set(candidates.get(i).point).sub(c0.point);
            e01.cross(temp, cross);
            double areaSq = cross.lengthSquared();
            if (areaSq > maxAreaSq) {
                maxAreaSq = areaSq;
                idx2 = i;
            }
        }
        Contact c2 = candidates.get(idx2);

        // 4. Ponto mais distante do centro do triangulo para maximizar a base de apoio
        Vector3d centroid = new Vector3d(c0.point).add(c1.point).add(c2.point).mul(1.0 / 3.0);
        int idx3 = idx0;
        double maxSpread = -1.0;
        for (int i = 0; i < candidates.size(); i++) {
            if (i == idx0 || i == idx1 || i == idx2) continue;
            double d = candidates.get(i).point.distanceSquared(centroid);
            if (d > maxSpread) {
                maxSpread = d;
                idx3 = i;
            }
        }

        out.add(c0);
        if (idx1 != idx0) out.add(c1);
        if (idx2 != idx0 && idx2 != idx1) out.add(c2);
        if (idx3 != idx0 && idx3 != idx1 && idx3 != idx2) out.add(candidates.get(idx3));
    }

    private static void generateEdgeContact(
            BoxView a,
            BoxView b,
            int axisIdxA,
            int axisIdxB,
            Vector3d normalBtoA,
            double penetration,
            RigidBody bodyA,
            RigidBody bodyB,
            double restitution,
            double friction,
            List<Contact> outContacts
    ) {
        // Ponto medio da aresta mais proxima de A (na direcao -normalBtoA)
        Vector3d ptA = new Vector3d(a.center);
        for (int i = 0; i < 3; i++) {
            if (i == axisIdxA) continue;
            double sign = a.axes[i].dot(normalBtoA) > 0.0 ? -1.0 : 1.0;
            ptA.fma(sign * a.extents[i], a.axes[i]);
        }

        // Ponto medio da aresta mais proxima de B (na direcao +normalBtoA)
        Vector3d ptB = new Vector3d(b.center);
        for (int i = 0; i < 3; i++) {
            if (i == axisIdxB) continue;
            double sign = b.axes[i].dot(normalBtoA) > 0.0 ? 1.0 : -1.0;
            ptB.fma(sign * b.extents[i], b.axes[i]);
        }

        Vector3d dirA = a.axes[axisIdxA];
        Vector3d dirB = b.axes[axisIdxB];
        Vector3d r = new Vector3d(ptA).sub(ptB);

        double dA = dirA.dot(r);
        double dB = dirB.dot(r);
        double e = dirA.dot(dirB);
        double denom = 1.0 - e * e;

        double s = 0.0;
        double t = 0.0;
        if (denom > 1e-6) {
            s = (e * dB - dA) / denom;
            t = (dB - e * dA) / denom;
        }
        s = Math.max(-a.extents[axisIdxA], Math.min(a.extents[axisIdxA], s));
        t = Math.max(-b.extents[axisIdxB], Math.min(b.extents[axisIdxB], t));

        Vector3d closestA = new Vector3d(ptA).fma(s, dirA);
        Vector3d closestB = new Vector3d(ptB).fma(t, dirB);
        Vector3d contactPt = new Vector3d(closestA).add(closestB).mul(0.5);

        outContacts.add(new Contact(bodyA, bodyB, contactPt, normalBtoA, penetration, restitution, friction));
    }
          }
