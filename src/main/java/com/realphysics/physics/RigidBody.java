package com.realphysics.physics;

import com.realphysics.config.PhysicsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

public class RigidBody {

    public final int id;
    public final BlockState blockState;
    public final MaterialPhysics.Properties material;
    public final boolean isSlime;

    // Estado atual e estado anterior (para interpolacao ultra suave no renderizador)
    public final Vector3d position = new Vector3d();
    public final Vector3d prevPosition = new Vector3d();
    public final Quaterniond orientation = new Quaterniond();
    public final Quaterniond prevOrientation = new Quaterniond();

    // Velocidades lineares (m/s) e angulares (rad/s)
    public final Vector3d velocity = new Vector3d();
    public final Vector3d angularVelocity = new Vector3d();

    // Acumuladores de forca e torque
    public final Vector3d forceAccum = new Vector3d();
    public final Vector3d torqueAccum = new Vector3d();

    // Dimensoes fisicas (meia-largura em cada eixo) e escala visual
    public final Vector3d halfExtents = new Vector3d();
    public final double scale;

    // Massa e tensor de inercia
    public final double mass;
    public final double invMass;
    public final Vector3d localInvInertia = new Vector3d();

    // Dados derivados em espaco de mundo (atualizados a cada substep)
    public final Matrix3d rotMatrix = new Matrix3d();
    public final Matrix3d invInertiaWorld = new Matrix3d();
    public final Vector3d axisX = new Vector3d(1, 0, 0);
    public final Vector3d axisY = new Vector3d(0, 1, 0);
    public final Vector3d axisZ = new Vector3d(0, 0, 1);

    // Broadphase AABB em espaco de mundo
    public double minX, minY, minZ;
    public double maxX, maxY, maxZ;

    // Estado de contato, sono e ciclo de vida
    public boolean sleeping = false;
    public double sleepTimer = 0.0;
    public boolean onGround = false;
    public boolean inWater = false;
    public double ageSeconds = 0.0;
    public double maxLifetimeSeconds;
    public boolean alive = true;
    public boolean dirtyNetwork = true;
    public double lastImpactSpeed = 0.0;

    // Fisica especial de adesao viscosa para Slime / Mel
    public boolean stuck = false;
    public final Vector3d stuckNormal = new Vector3d();
    public BlockPos stuckSupportPos = null;
    public int stuckToBodyId = -1;
    public double stuckTimer = 0.0;
    public double slimeDripCooldown = 0.0;

    // Matrizes temporarias reutilizaveis
    private final Matrix3d tempMat = new Matrix3d();
    private final Matrix3d tempRotT = new Matrix3d();

    public RigidBody(int id, BlockState blockState, Vector3d startPos, double scale) {
        this.id = id;
        this.blockState = blockState;
        this.material = MaterialPhysics.getProperties(blockState);
        this.isSlime = (this.material.category == MaterialPhysics.MaterialCategory.SLIME
                || this.material.category == MaterialPhysics.MaterialCategory.HONEY);
        this.scale = Math.max(0.25, Math.min(1.0, scale));

        this.position.set(startPos);
        this.prevPosition.set(startPos);
        this.orientation.identity();
        this.prevOrientation.identity();

        double he = 0.495 * this.scale;
        this.halfExtents.set(he, he, he);

        double volume = (2.0 * he) * (2.0 * he) * (2.0 * he);
        this.mass = Math.max(0.15, this.material.density * volume);
        this.invMass = 1.0 / this.mass;

        double sx = 2.0 * halfExtents.x;
        double sy = 2.0 * halfExtents.y;
        double sz = 2.0 * halfExtents.z;
        double ix = (1.0 / 12.0) * mass * (sy * sy + sz * sz);
        double iy = (1.0 / 12.0) * mass * (sx * sx + sz * sz);
        double iz = (1.0 / 12.0) * mass * (sx * sx + sy * sy);
        this.localInvInertia.set(1.0 / ix, 1.0 / iy, 1.0 / iz);

        this.maxLifetimeSeconds = PhysicsConfig.bodyLifetimeSeconds;
        updateDerivedData();
    }

    public void clearStick() {
        this.stuck = false;
        this.stuckSupportPos = null;
        this.stuckToBodyId = -1;
        this.stuckTimer = 0.0;
    }

    public void savePreviousState() {
        prevPosition.set(position);
        prevOrientation.set(orientation);
    }

    public void updateDerivedData() {
        orientation.normalize();
        orientation.get(rotMatrix);

        rotMatrix.getColumn(0, axisX);
        rotMatrix.getColumn(1, axisY);
        rotMatrix.getColumn(2, axisZ);

        tempMat.set(
                rotMatrix.m00 * localInvInertia.x, rotMatrix.m01 * localInvInertia.x, rotMatrix.m02 * localInvInertia.x,
                rotMatrix.m10 * localInvInertia.y, rotMatrix.m11 * localInvInertia.y, rotMatrix.m12 * localInvInertia.y,
                rotMatrix.m20 * localInvInertia.z, rotMatrix.m21 * localInvInertia.z, rotMatrix.m22 * localInvInertia.z
        );
        rotMatrix.transpose(tempRotT);
        tempMat.mul(tempRotT, invInertiaWorld);

        double ex = Math.abs(axisX.x) * halfExtents.x + Math.abs(axisY.x) * halfExtents.y + Math.abs(axisZ.x) * halfExtents.z;
        double ey = Math.abs(axisX.y) * halfExtents.x + Math.abs(axisY.y) * halfExtents.y + Math.abs(axisZ.y) * halfExtents.z;
        double ez = Math.abs(axisX.z) * halfExtents.x + Math.abs(axisY.z) * halfExtents.y + Math.abs(axisZ.z) * halfExtents.z;

        minX = position.x - ex;
        minY = position.y - ey;
        minZ = position.z - ez;
        maxX = position.x + ex;
        maxY = position.y + ey;
        maxZ = position.z + ez;
    }

    public void applyForce(double fx, double fy, double fz) {
        if (sleeping) {
            if (fx * fx + fy * fy + fz * fz > 0.25) {
                wakeUp();
            } else {
                return;
            }
        }
        forceAccum.add(fx, fy, fz);
    }

    public void applyForceAtWorldPoint(Vector3d force, Vector3d worldPoint) {
        if (sleeping) {
            if (force.lengthSquared() > 0.25) {
                wakeUp();
            } else {
                return;
            }
        }
        forceAccum.add(force);
        double rx = worldPoint.x - position.x;
        double ry = worldPoint.y - position.y;
        double rz = worldPoint.z - position.z;
        torqueAccum.add(
                ry * force.z - rz * force.y,
                rz * force.x - rx * force.z,
                rx * force.y - ry * force.x
        );
    }

    public void applyImpulse(Vector3d impulse, Vector3d contactOffset) {
        if (sleeping) {
            wakeUp();
        }
        velocity.fma(invMass, impulse);

        double tx = contactOffset.y * impulse.z - contactOffset.z * impulse.y;
        double ty = contactOffset.z * impulse.x - contactOffset.x * impulse.z;
        double tz = contactOffset.x * impulse.y - contactOffset.y * impulse.x;

        double dwx = invInertiaWorld.m00 * tx + invInertiaWorld.m10 * ty + invInertiaWorld.m20 * tz;
        double dwy = invInertiaWorld.m01 * tx + invInertiaWorld.m11 * ty + invInertiaWorld.m21 * tz;
        double dwz = invInertiaWorld.m02 * tx + invInertiaWorld.m12 * ty + invInertiaWorld.m22 * tz;
        angularVelocity.add(dwx, dwy, dwz);
    }

    public void applyLinearImpulse(double jx, double jy, double jz) {
        if (sleeping) {
            wakeUp();
        }
        velocity.add(jx * invMass, jy * invMass, jz * invMass);
    }

    public void getPointVelocity(Vector3d r, Vector3d dest) {
        dest.set(
                velocity.x + (angularVelocity.y * r.z - angularVelocity.z * r.y),
                velocity.y + (angularVelocity.z * r.x - angularVelocity.x * r.z),
                velocity.z + (angularVelocity.x * r.y - angularVelocity.y * r.x)
        );
    }

    public double getAngularFactor(Vector3d r, Vector3d axis) {
        double cx = r.y * axis.z - r.z * axis.y;
        double cy = r.z * axis.x - r.x * axis.z;
        double cz = r.x * axis.y - r.y * axis.x;

        double ix = invInertiaWorld.m00 * cx + invInertiaWorld.m10 * cy + invInertiaWorld.m20 * cz;
        double iy = invInertiaWorld.m01 * cx + invInertiaWorld.m11 * cy + invInertiaWorld.m21 * cz;
        double iz = invInertiaWorld.m02 * cx + invInertiaWorld.m12 * cy + invInertiaWorld.m22 * cz;

        double rx = iy * r.z - iz * r.y;
        double ry = iz * r.x - ix * r.z;
        double rz = ix * r.y - iy * r.x;

        return rx * axis.x + ry * axis.y + rz * axis.z;
    }

    public void integrateVelocities(double dt) {
        if (sleeping) {
            forceAccum.zero();
            torqueAccum.zero();
            return;
        }

        velocity.fma(invMass * dt, forceAccum);

        double ax = invInertiaWorld.m00 * torqueAccum.x + invInertiaWorld.m10 * torqueAccum.y + invInertiaWorld.m20 * torqueAccum.z;
        double ay = invInertiaWorld.m01 * torqueAccum.x + invInertiaWorld.m11 * torqueAccum.y + invInertiaWorld.m21 * torqueAccum.z;
        double az = invInertiaWorld.m02 * torqueAccum.x + invInertiaWorld.m12 * torqueAccum.y + invInertiaWorld.m22 * torqueAccum.z;
        angularVelocity.add(ax * dt, ay * dt, az * dt);

        double extraVisc = stuck ? 5.2 : 0.0;
        double linDamp = Math.max(0.0, 1.0 - (material.airDrag + (inWater ? 2.6 : 0.08) + extraVisc) * dt);
        double angDamp = Math.max(0.0, 1.0 - (material.airDrag * 1.5 + (inWater ? 3.2 : 0.22) + extraVisc * 1.4) * dt);
        velocity.mul(linDamp);
        angularVelocity.mul(angDamp);

        double maxSpeed = 42.0;
        double speedSq = velocity.lengthSquared();
        if (speedSq > maxSpeed * maxSpeed) {
            velocity.mul(maxSpeed / Math.sqrt(speedSq));
        }

        double maxSpin = 22.0;
        double spinSq = angularVelocity.lengthSquared();
        if (spinSq > maxSpin * maxSpin) {
            angularVelocity.mul(maxSpin / Math.sqrt(spinSq));
        }

        forceAccum.zero();
        torqueAccum.zero();
    }

    public void integratePositions(double dt) {
        if (sleeping) {
            return;
        }

        position.fma(dt, velocity);

        double halfDt = 0.5 * dt;
        double wx = angularVelocity.x * halfDt;
        double wy = angularVelocity.y * halfDt;
        double wz = angularVelocity.z * halfDt;

        double qx = orientation.x;
        double qy = orientation.y;
        double qz = orientation.z;
        double qw = orientation.w;

        double dqx = wx * qw + wy * qz - wz * qy;
        double dqy = wy * qw + wz * qx - wx * qz;
        double dqz = wz * qw + wx * qy - wy * qx;
        double dqw = -wx * qx - wy * qy - wz * qz;

        orientation.set(qx + dqx, qy + dqy, qz + dqz, qw + dqw).normalize();
        updateDerivedData();
        dirtyNetwork = true;
    }

    public void updateSleepState(double dt) {
        if (!PhysicsConfig.sleepOptimization) {
            sleeping = false;
            sleepTimer = 0.0;
            return;
        }
        if (sleeping || (isSlime && stuck && Math.abs(stuckNormal.y) < 0.7)) {
            return;
        }

        double linSq = velocity.lengthSquared();
        double angSq = angularVelocity.lengthSquared();

        if ((onGround || stuck) && !inWater && linSq < 0.018 && angSq < 0.035) {
            sleepTimer += dt;
            if (sleepTimer >= 0.65) {
                sleeping = true;
                velocity.zero();
                angularVelocity.zero();
                forceAccum.zero();
                torqueAccum.zero();
                dirtyNetwork = true;
            }
        } else {
            sleepTimer = 0.0;
        }
    }

    public void wakeUp() {
        if (sleeping) {
            sleeping = false;
            sleepTimer = 0.0;
            dirtyNetwork = true;
        }
    }

    public boolean overlapsAabb(RigidBody other) {
        return this.minX <= other.maxX && this.maxX >= other.minX
                && this.minY <= other.maxY && this.maxY >= other.minY
                && this.minZ <= other.maxZ && this.maxZ >= other.minZ;
    }

    public float getFadeScale() {
        double remaining = maxLifetimeSeconds - ageSeconds;
        if (remaining >= 1.2) {
            return (float) scale;
        }
        if (remaining <= 0.0) {
            return 0.0f;
        }
        float t = (float) (remaining / 1.2);
        return (float) scale * (t * t * (3.0f - 2.0f * t));
    }
}
